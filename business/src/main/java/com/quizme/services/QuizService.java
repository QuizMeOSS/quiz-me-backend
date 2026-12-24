package com.quizme.services;

import com.quizme.aspects.Idempotent;
import com.quizme.dto.NewQuizDto;
import com.quizme.dto.QuizChoiceReportDto;
import com.quizme.dto.QuizDto;
import com.quizme.dto.QuizQuestionAttemptDto;
import com.quizme.dto.QuizQuestionReportDto;
import com.quizme.dto.QuizReportDto;
import com.quizme.dto.SubmittedQuizDto;
import com.quizme.entities.*;
import com.quizme.exceptionhandler.result.Failure;
import com.quizme.exceptionhandler.result.FailureReason;
import com.quizme.exceptionhandler.result.Result;
import com.quizme.repos.QuestionRepo;
import com.quizme.repos.QuizAttemptRepo;
import com.quizme.repos.QuizRepo;
import com.quizme.services.questionspicker.InsufficientQuestionsException;
import com.quizme.services.questionspicker.QuestionsPickerContext;
import com.quizme.services.questionspicker.QuestionsPickerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class QuizService {

    private final QuestionRepo questionRepo;
    private final QuizRepo quizRepo;
    private final QuizAttemptRepo quizAttemptRepo;
    private final QuestionsPickerFactory questionsPickerFactory;

    private final TransactionTemplate transactionTemplate;

    @Autowired
    public QuizService(
            QuestionRepo questionRepo,
            QuizAttemptRepo quizAttemptRepo,
            TransactionTemplate transactionTemplate,
            QuizRepo quizRepo
    ) {
        this(questionRepo, quizRepo, quizAttemptRepo, transactionTemplate, new QuestionsPickerFactory());
    }

    QuizService(
            QuestionRepo questionRepo,
            QuizRepo quizRepo,
            QuizAttemptRepo quizAttemptRepo,
            TransactionTemplate transactionTemplate,
            QuestionsPickerFactory questionsPickerFactory
    ) {
        this.questionRepo = questionRepo;
        this.quizRepo = quizRepo;
        this.quizAttemptRepo = quizAttemptRepo;
        this.transactionTemplate = transactionTemplate;
        this.questionsPickerFactory = questionsPickerFactory;
    }

    @Idempotent(payload = "requestDto")
    public Result<QuizDto> createQuiz(NewQuizDto requestDto, User user, String idempotencyKey) {
        var questionsPicker = questionsPickerFactory.createPicker(requestDto.questionsPickingStrategy(),
                new QuestionsPickerContext(user, questionRepo, requestDto.categoryIds()));
        Set<Question> pickedQuestions;
        try {
            pickedQuestions = questionsPicker.pick(requestDto.questionsCount());
        } catch (InsufficientQuestionsException e) {
            return Result.failure(new Failure(FailureReason.VALIDATION_FAILED,
                    String.format("Requested quiz to contain %d questions, " +
                                    "but user has %d applicable questions only",
                            e.getRequestedCount(),
                            e.getAvailableCount())));
        }

        var quiz = new Quiz(user);
        quiz.setQuestions(pickedQuestions.stream().map(q -> new QuizQuestion(quiz, q))
                .collect(Collectors.toSet()));
        var savedQuiz = saveQuizAndChoices(quiz);

        return Result.success(QuizDto.fromEntity(savedQuiz));
    }

    private Quiz saveQuizAndChoices(Quiz quiz) {
        // We use a transaction to ensure both user and identity are created atomically
        // @Transactional annotation cannot be used because the method is called from within the same class
        // and thus would not be proxied by Spring for transaction management
        // so we use TransactionTemplate instead
        return transactionTemplate.execute(_ -> {
            var savedQuiz = quizRepo.saveAndFlush(quiz);
            for (var quizQuestion : savedQuiz.getQuestions()) {
                Set<QuizChoice> choices = quizQuestion.getQuestion().getChoices().stream()
                        .map(c -> new QuizChoice(
                                savedQuiz.getId(),
                                quizQuestion.getId().getQuestionId(),
                                c.getId().getChoiceId(),
                                c.getChoice(),
                                c.isCorrect()
                        ))
                        .collect(Collectors.toSet());
                quizQuestion.setChoices(choices);
            }
            return savedQuiz;
        });
    }

    public Result<QuizReportDto> submitQuiz(SubmittedQuizDto requestDto, User user) {
        return transactionTemplate.execute(_ -> submitQuizInTransaction(requestDto, user));
    }

    private Result<QuizReportDto> submitQuizInTransaction(SubmittedQuizDto requestDto, User user) {
        var quiz = quizRepo.findWithQuestionsById(requestDto.quizId())
                // quiz ids are auto-incrementing so no collision should happen, but just for safety.
                .filter(q -> Objects.equals(q.getUser().getId(), user.getId()))
                .orElse(null);
        if (quiz == null) {
            return Result.failure(new Failure(FailureReason.NOT_FOUND, "Quiz not found"));
        }
        if (quiz.getSubmittedAt() != null) {
            return Result.failure(new Failure(FailureReason.VALIDATION_FAILED, "Quiz already submitted"));
        }

        var attempts = requestDto.attempts() == null ? List.<QuizQuestionAttemptDto>of() : requestDto.attempts();
        var selectedChoices = groupSelectedChoices(attempts);
        var invalidAttempt = findInvalidAttempt(quiz, attempts);
        if (invalidAttempt != null) {
            return Result.failure(invalidAttempt);
        }
        var unanswered = quiz.getQuestions().stream()
                .anyMatch(qq -> !selectedChoices.containsKey(qq.getId().getQuestionId()));
        if (unanswered) {
            return Result.failure(new Failure(FailureReason.VALIDATION_FAILED,
                    "All questions must be answered"));
        }

        quiz.setSubmittedAt(LocalDateTime.now());
        saveQuizAttempts(requestDto.quizId(), selectedChoices);
        // update existing quiz
        quizRepo.save(quiz);

        return Result.success(buildReport(quiz, selectedChoices));
    }

    /**
     * @return the chosen choices ids of each question
     */
    private Map<Long, Set<Short>> groupSelectedChoices(List<QuizQuestionAttemptDto> attempts) {
        var selected = new HashMap<Long, Set<Short>>();
        attempts.forEach(a -> selected.computeIfAbsent(a.questionId(), _ -> new HashSet<>()).add(a.choiceId()));
        return selected;
    }

    private Failure findInvalidAttempt(Quiz quiz, List<QuizQuestionAttemptDto> attempts) {
        var choicesByQuestion = quiz.getQuestions().stream()
                .collect(Collectors.toMap(qq -> qq.getId().getQuestionId(),
                        qq -> qq.getChoices().stream().map(c -> c.getId().getChoiceId())
                                .collect(Collectors.toSet())));
        for (var attempt : attempts) {
            var choices = choicesByQuestion.get(attempt.questionId());
            if (choices == null) {
                return new Failure(FailureReason.VALIDATION_FAILED,
                        String.format("Question %d is not part of the quiz", attempt.questionId()));
            }
            if (!choices.contains(attempt.choiceId())) {
                return new Failure(FailureReason.VALIDATION_FAILED,
                        String.format("Choice %d is not a choice of question %d",
                                attempt.choiceId(), attempt.questionId()));
            }
        }
        return null;
    }

    private void saveQuizAttempts(long quizId, Map<Long, Set<Short>> selectedChoices) {
        var quizAttempts = selectedChoices.entrySet().stream()
                .flatMap(e -> e.getValue().stream().map(choiceId -> new QuizAttempt(quizId, e.getKey(), choiceId)))
                .toList();
        quizAttemptRepo.saveAll(quizAttempts);
    }

    private QuizReportDto buildReport(Quiz quiz, Map<Long, Set<Short>> selectedChoices) {
        var questions = quiz.getQuestions().stream()
                .sorted(Comparator.comparingLong(qq -> qq.getId().getQuestionId()))
                .map(qq -> buildQuestionReport(qq, selectedChoices.get(qq.getId().getQuestionId())))
                .toList();
        return QuizReportDto.of(quiz.getId(), questions);
    }

    private QuizQuestionReportDto buildQuestionReport(QuizQuestion quizQuestion, Set<Short> selected) {
        var choices = quizQuestion.getChoices().stream()
                .sorted(Comparator.comparingInt(c -> c.getId().getChoiceId()))
                .map(c -> new QuizChoiceReportDto(c.getId().getChoiceId(), c.getChoice(), c.isCorrect(),
                        selected.contains(c.getId().getChoiceId())))
                .toList();
        // answered correctly only when all the correct choices, and nothing else, are chosen
        var isCorrect = choices.stream().allMatch(c -> c.isCorrect() == c.selected());
        return new QuizQuestionReportDto(quizQuestion.getId().getQuestionId(),
                quizQuestion.getQuestion().getQuestion(), isCorrect, choices);
    }
}

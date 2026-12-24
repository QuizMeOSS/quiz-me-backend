package com.quizme.services;

import com.quizme.dto.*;
import com.quizme.entities.*;
import com.quizme.exceptionhandler.result.Failure;
import com.quizme.exceptionhandler.result.FailureReason;
import com.quizme.exceptionhandler.result.Result;
import com.quizme.repos.QuestionRepo;
import com.quizme.repos.QuizAttemptRepo;
import com.quizme.repos.QuizRepo;
import com.quizme.services.questionspicker.QuestionsPicker;
import com.quizme.services.questionspicker.QuestionsPickerFactory;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class QuizServiceTest {

    private static final User user = mock(User.class);

    @Mock
    private QuestionRepo questionRepo;
    @Mock
    private QuizRepo quizRepo;
    @Mock
    private QuizAttemptRepo quizAttemptRepo;
    @Mock
    private TransactionTemplate transactionTemplate;

    private QuizService quizService;

    @BeforeEach
    void setup() {
        quizService = new QuizService(questionRepo, quizRepo, quizAttemptRepo, transactionTemplate, new QuestionsPickerFactory());
    }

    /**
     * If the available questions are less than
     * the questions count requested for the quiz, an error is returned.
     */
    @Test
    void createQuiz_returnsFailure_whenInsufficientQuestions() {
        when(questionRepo.findRandomIdsByUser(any(), any(), anyBoolean(), anyInt())).thenReturn(List.of(1L, 2L));
        var result = quizService.createQuiz(
                new NewQuizDto(3, QuestionsPicker.Strategy.RANDOM),
                mock(User.class), "k");

        assertEquals(Result.failure(new Failure(FailureReason.VALIDATION_FAILED,
                "Requested quiz to contain 3 questions, but user " +
                        "has 2 applicable questions only")), result);
    }

    /**
     * If user has 4 questions, and quiz needs 3 questions,
     * only 3 questions are used in the quiz.
     */
    @Test
    void createQuiz_returnsQuiz_whenSufficientQuestions() {
        var q1 = new Question(user, "question1", Collections.emptySet());
        var q2 = new Question(user, "question2", Collections.emptySet());
        var q3 = new Question(user, "question3", Collections.emptySet());
        var q4 = new Question(user, "question4", Collections.emptySet());

        var expectedQuestionsPool = Set.of(
                new QuizQuestionDto(q1.getId(), q1.getQuestion(),
                        QuestionChoiceDto.fromEntities(q1.getChoices()),
                        q1.getCategories().stream().map(Category::getId).collect(Collectors.toSet()), q1.getCreatedAt()),
                new QuizQuestionDto(q2.getId(), q2.getQuestion(),
                        QuestionChoiceDto.fromEntities(q2.getChoices()),
                        q2.getCategories().stream().map(Category::getId).collect(Collectors.toSet()), q2.getCreatedAt()),
                new QuizQuestionDto(q3.getId(), q3.getQuestion(),
                        QuestionChoiceDto.fromEntities(q3.getChoices()),
                        q3.getCategories().stream().map(Category::getId).collect(Collectors.toSet()), q3.getCreatedAt()),
                new QuizQuestionDto(q4.getId(), q4.getQuestion(),
                        QuestionChoiceDto.fromEntities(q4.getChoices()),
                        q4.getCategories().stream().map(Category::getId).collect(Collectors.toSet()), q4.getCreatedAt())
        );

        when(quizRepo.saveAndFlush(any())).thenAnswer(i -> i.getArguments()[0]);
        stubPickedQuestions(q1, q2, q3);
        when(transactionTemplate.execute(any()))
                .thenAnswer(invocation -> {
                    TransactionCallback<?> callback = invocation.getArgument(0);
                    return callback.doInTransaction(null);
                });

        Result<QuizDto> result;
        // mock LocalDateTime
        LocalDateTime fixedDate = LocalDateTime.of(2026, 1, 1, 12, 0);
        try (MockedStatic<LocalDateTime> mockedLocalDateTime = Mockito.mockStatic(LocalDateTime.class)) {
            mockedLocalDateTime.when(LocalDateTime::now).thenReturn(fixedDate);
            result = quizService.createQuiz(
                    new NewQuizDto(3, QuestionsPicker.Strategy.RANDOM),
                    user,
                    "k");
        }

        assertEquals(fixedDate, result.success().createdAt());
        assertEquals(3, result.success().questions().size());
        // the 3 picked questions should be originated from the 4 source questions
        assertTrue(expectedQuestionsPool.containsAll(result.success().questions()));
    }

    @Test
    void createQuiz_storesQuizInDatabase_WHEN_successful() {
        var q1 = new Question(user, "question1", Collections.emptySet());
        var q2 = new Question(user, "question2", Collections.emptySet());
        when(quizRepo.saveAndFlush(any())).thenAnswer(i -> i.getArguments()[0]);
        stubPickedQuestions(q1, q2);
        when(transactionTemplate.execute(any()))
                .thenAnswer(invocation -> {
                    TransactionCallback<?> callback = invocation.getArgument(0);
                    return callback.doInTransaction(null);
                });

        Quiz expectedQuiz;

        // mock LocalDateTime
        LocalDateTime fixedDate = LocalDateTime.of(2026, 1, 1, 12, 0);
        try (MockedStatic<LocalDateTime> mockedLocalDateTime = Mockito.mockStatic(LocalDateTime.class)) {
            mockedLocalDateTime.when(LocalDateTime::now).thenReturn(fixedDate);
            quizService.createQuiz(
                    new NewQuizDto(2, QuestionsPicker.Strategy.RANDOM),
                    user,
                    "k");
            expectedQuiz = new Quiz(user);
            expectedQuiz.setQuestions(Set.of(new QuizQuestion(expectedQuiz, q1), new QuizQuestion(expectedQuiz, q2)));
        }

        ArgumentCaptor<Quiz> captor = ArgumentCaptor.forClass(Quiz.class);
        verify(quizRepo).saveAndFlush(captor.capture());
        Quiz actualQuiz = captor.getValue();

        assertEquals(expectedQuiz.getQuestions(), actualQuiz.getQuestions());
        assertEquals(expectedQuiz.getCreatedAt(), actualQuiz.getCreatedAt());
        assertEquals(expectedQuiz.getSubmittedAt(), actualQuiz.getSubmittedAt());
    }

    @Test
    void createQuiz_SETS_quizChoices_WHEN_successful() {
        var q1 = new Question(user, "question1", Collections.emptySet());
        q1.setChoices(Set.of(new QuestionChoice(0, (short) 1, "C1", true)));
        var q2 = new Question(user, "question2", Collections.emptySet());
        q2.setChoices(Set.of(new QuestionChoice(0, (short) 1, "C2", true),
                new QuestionChoice(0, (short) 2, "C3", false)));
        when(quizRepo.saveAndFlush(any())).thenAnswer(i -> i.getArguments()[0]);
        stubPickedQuestions(q1, q2);
        when(transactionTemplate.execute(any()))
                .thenAnswer(invocation -> {
                    TransactionCallback<?> callback = invocation.getArgument(0);
                    return callback.doInTransaction(null);
                });

        Quiz expectedQuiz;
        // mock LocalDateTime
        LocalDateTime fixedDate = LocalDateTime.of(2026, 1, 1, 12, 0);
        try (MockedStatic<LocalDateTime> mockedLocalDateTime = Mockito.mockStatic(LocalDateTime.class)) {
            mockedLocalDateTime.when(LocalDateTime::now).thenReturn(fixedDate);
            quizService.createQuiz(
                    new NewQuizDto(2, QuestionsPicker.Strategy.RANDOM),
                    user,
                    "k");
            expectedQuiz = new Quiz(user);
            var expectedQuizQuestion1 = new QuizQuestion(expectedQuiz, q1);
            var expectedQuizQuestion2 = new QuizQuestion(expectedQuiz, q2);
            expectedQuizQuestion1.setChoices(Set.of(new QuizChoice(0, expectedQuizQuestion1.getId().getQuestionId(), (short) 1, "C1", true)));
            expectedQuizQuestion2.setChoices(Set.of(new QuizChoice(0, expectedQuizQuestion2.getId().getQuestionId(), (short) 1, "C2", true),
                    new QuizChoice(0, expectedQuizQuestion2.getId().getQuestionId(), (short) 2, "C3", false)));
            expectedQuiz.setQuestions(Set.of(expectedQuizQuestion1, expectedQuizQuestion2));
        }

        ArgumentCaptor<Quiz> captor = ArgumentCaptor.forClass(Quiz.class);
        verify(quizRepo).saveAndFlush(captor.capture());
        Quiz actualQuiz = captor.getValue();

        actualQuiz.getQuestions().forEach(actualQQ -> {
            QuizQuestion expectedQQ = expectedQuiz.getQuestions().stream()
                    .filter(q -> q.equals(actualQQ))
                    .findFirst().orElseThrow();
            assertEquals(
                    new HashSet<>(expectedQQ.getChoices()),
                    new HashSet<>(actualQQ.getChoices())
            );
        });
    }

    @Test
    void createQuiz_doesNotStoreQuizInDatabase_WHEN_insufficientQuestions() {
        when(questionRepo.findRandomIdsByUser(any(), any(), anyBoolean(), anyInt())).thenReturn(List.of(1L));

        // insufficient questions
        quizService.createQuiz(
                new NewQuizDto(2, QuestionsPicker.Strategy.RANDOM),
                user,
                "k");

        verify(quizRepo, never()).save(any());
    }

    /**
     * The database picks the random questions, so the repo returns only the picked ones.
     */
    private void stubPickedQuestions(Question... picked) {
        when(questionRepo.findRandomIdsByUser(any(), any(), anyBoolean(), anyInt()))
                .thenReturn(Stream.of(picked).map(Question::getId).toList());
        when(questionRepo.findAllWithChoicesByUserAndIdIn(any(), any(), any())).thenReturn(List.of(picked));
    }

    private void runTransactionCallbacks() {
        when(transactionTemplate.execute(any()))
                .thenAnswer(invocation -> {
                    TransactionCallback<?> callback = invocation.getArgument(0);
                    return callback.doInTransaction(null);
                });
    }

    private QuizQuestion quizQuestion(Quiz quiz, long questionId, QuizChoice... choices) throws Exception {
        var question = new Question(user, "question" + questionId, Collections.emptySet());
        EntitiesTestUtils.setId(question, questionId);
        var quizQuestion = new QuizQuestion(quiz, question);
        quizQuestion.setChoices(Set.of(choices));
        return quizQuestion;
    }

    private QuizChoice quizChoice(long questionId, int choiceId, boolean isCorrect) {
        return new QuizChoice(0, questionId, (short) choiceId, "c" + choiceId, isCorrect);
    }

    /**
     * Question 1 has a single correct choice (1) out of 2 choices,
     * question 2 has 2 correct choices (1, 2) out of 3 choices.
     */
    private Quiz quizWithTwoQuestions() throws Exception {
        var quiz = new Quiz(user);
        quiz.setQuestions(Set.of(
                quizQuestion(quiz, 1, quizChoice(1, 1, true), quizChoice(1, 2, false)),
                quizQuestion(quiz, 2, quizChoice(2, 1, true), quizChoice(2, 2, true), quizChoice(2, 3, false))
        ));
        return quiz;
    }

    private List<QuizQuestionAttemptDto> attempts(long questionId, int... choiceIds) {
        return Arrays.stream(choiceIds).mapToObj(c -> new QuizQuestionAttemptDto(questionId, (short) c)).toList();
    }

    private List<QuizQuestionAttemptDto> allCorrectAttempts() {
        return Stream.concat(attempts(1, 1).stream(), attempts(2, 1, 2).stream()).toList();
    }

    @Test
    void submitQuiz_setsQuizSubmittedAt_WHEN_validRequest() throws Exception {
        var quiz = quizWithTwoQuestions();
        var submittedQuizDto = new SubmittedQuizDto(0, allCorrectAttempts());
        when(quizRepo.findWithQuestionsById(0)).thenReturn(Optional.of(quiz));
        runTransactionCallbacks();
        LocalDateTime fixedDate = LocalDateTime.of(2026, 1, 1, 12, 0);

        try (MockedStatic<LocalDateTime> mockedLocalDateTime = Mockito.mockStatic(LocalDateTime.class)) {
            mockedLocalDateTime.when(LocalDateTime::now).thenReturn(fixedDate);
            quizService.submitQuiz(submittedQuizDto, user);
        }

        assertEquals(fixedDate, quiz.getSubmittedAt());
    }

    @Test
    void submitQuiz_STORES_quiz_WHEN_validRequest() throws Exception {
        var quiz = quizWithTwoQuestions();
        when(quizRepo.findWithQuestionsById(0)).thenReturn(Optional.of(quiz));
        runTransactionCallbacks();

        quizService.submitQuiz(new SubmittedQuizDto(0, allCorrectAttempts()), user);
        verify(quizRepo).save(quiz);
    }

    @Test
    void submitQuiz_STORES_oneAttemptPerChosenChoice_WHEN_validRequest() throws Exception {
        var quiz = quizWithTwoQuestions();
        var submittedQuizDto = new SubmittedQuizDto(0, allCorrectAttempts());
        when(quizRepo.findWithQuestionsById(0)).thenReturn(Optional.of(quiz));
        runTransactionCallbacks();

        quizService.submitQuiz(submittedQuizDto, user);
        verify(quizAttemptRepo).saveAll(
                List.of(
                        new QuizAttempt(0, 1L, (short) 1),
                        new QuizAttempt(0, 2L, (short) 1),
                        new QuizAttempt(0, 2L, (short) 2)
                )
        );
    }

    @Test
    void submitQuiz_RETURNS_fullScoreReport_WHEN_allCorrectChoicesChosen() throws Exception {
        var quiz = quizWithTwoQuestions();
        when(quizRepo.findWithQuestionsById(0)).thenReturn(Optional.of(quiz));
        runTransactionCallbacks();

        var report = quizService.submitQuiz(new SubmittedQuizDto(0, allCorrectAttempts()), user).success();

        assertEquals(2, report.correctCount());
        assertEquals(2, report.totalCount());
        assertEquals(100.0, report.percentage());
        assertTrue(report.questions().stream().allMatch(QuizQuestionReportDto::isCorrect));
    }

    /**
     * Question 1: a wrong choice is chosen.
     * Question 2: only one of its two correct choices is chosen.
     * Both are incorrect, and the report still shows which choices are correct.
     */
    @Test
    void submitQuiz_RETURNS_incorrectQuestionsInReport_WHEN_wrongOrPartialChoices() throws Exception {
        var quiz = quizWithTwoQuestions();
        var attempts = Stream.concat(attempts(1, 2).stream(), attempts(2, 1).stream()).toList();
        when(quizRepo.findWithQuestionsById(0)).thenReturn(Optional.of(quiz));
        runTransactionCallbacks();

        var report = quizService.submitQuiz(new SubmittedQuizDto(0, attempts), user).success();

        assertEquals(0, report.correctCount());
        assertEquals(2, report.totalCount());
        assertEquals(0.0, report.percentage());
        assertEquals(List.of(
                new QuizQuestionReportDto(1, "question1", false, List.of(
                        new QuizChoiceReportDto(1, "c1", true, false),
                        new QuizChoiceReportDto(2, "c2", false, true))),
                new QuizQuestionReportDto(2, "question2", false, List.of(
                        new QuizChoiceReportDto(1, "c1", true, true),
                        new QuizChoiceReportDto(2, "c2", true, false),
                        new QuizChoiceReportDto(3, "c3", false, false)))
        ), report.questions());
    }

    @Test
    void submitQuiz_RETURNS_percentage_WHEN_someQuestionsAnsweredCorrectly() throws Exception {
        var quiz = quizWithTwoQuestions();
        var attempts = Stream.concat(attempts(1, 1).stream(), attempts(2, 1, 3).stream()).toList();
        when(quizRepo.findWithQuestionsById(0)).thenReturn(Optional.of(quiz));
        runTransactionCallbacks();

        var report = quizService.submitQuiz(new SubmittedQuizDto(0, attempts), user).success();

        assertEquals(1, report.correctCount());
        assertEquals(2, report.totalCount());
        assertEquals(50.0, report.percentage());
    }

    @Test
    void submitQuiz_RETURNS_notFound_WHEN_quizNotFound() {
        var submittedQuizDto = new SubmittedQuizDto(0, List.of());
        when(quizRepo.findWithQuestionsById(0)).thenReturn(Optional.empty());
        runTransactionCallbacks();

        var result = quizService.submitQuiz(submittedQuizDto, user);
        assertEquals(Result.failure(new Failure(FailureReason.NOT_FOUND, "Quiz not found")),
                result);

    }

    @Test
    void submitQuiz_RETURNS_notFound_WHEN_quizBelongsToAnotherUser() throws Exception {
        var otherUser = mock(User.class);
        when(otherUser.getId()).thenReturn(5L);
        when(quizRepo.findWithQuestionsById(0)).thenReturn(Optional.of(quizWithTwoQuestions()));
        runTransactionCallbacks();

        var result = quizService.submitQuiz(new SubmittedQuizDto(0, allCorrectAttempts()), otherUser);

        assertEquals(Result.failure(new Failure(FailureReason.NOT_FOUND, "Quiz not found")), result);
        verify(quizAttemptRepo, never()).saveAll(any());
    }

    @Test
    void submitQuiz_RETURNS_validationFailed_WHEN_quizAlreadySubmitted() throws Exception {
        var quiz = quizWithTwoQuestions();
        quiz.setSubmittedAt(LocalDateTime.of(2026, 1, 1, 12, 0));
        when(quizRepo.findWithQuestionsById(0)).thenReturn(Optional.of(quiz));
        runTransactionCallbacks();

        var result = quizService.submitQuiz(new SubmittedQuizDto(0, allCorrectAttempts()), user);

        assertEquals(Result.failure(new Failure(FailureReason.VALIDATION_FAILED, "Quiz already submitted")),
                result);
        verify(quizAttemptRepo, never()).saveAll(any());
    }

    @Test
    void submitQuiz_RETURNS_validationFailed_WHEN_questionNotAnswered() throws Exception {
        when(quizRepo.findWithQuestionsById(0)).thenReturn(Optional.of(quizWithTwoQuestions()));
        runTransactionCallbacks();

        var result = quizService.submitQuiz(new SubmittedQuizDto(0, attempts(1, 1)), user);

        assertEquals(Result.failure(new Failure(FailureReason.VALIDATION_FAILED, "All questions must be answered")),
                result);
        verify(quizAttemptRepo, never()).saveAll(any());
    }

    @Test
    void submitQuiz_RETURNS_validationFailed_WHEN_choiceNotInQuestion() throws Exception {
        var attempts = Stream.concat(attempts(1, 3).stream(), attempts(2, 1).stream()).toList();
        when(quizRepo.findWithQuestionsById(0)).thenReturn(Optional.of(quizWithTwoQuestions()));
        runTransactionCallbacks();

        var result = quizService.submitQuiz(new SubmittedQuizDto(0, attempts), user);

        assertEquals(Result.failure(new Failure(FailureReason.VALIDATION_FAILED,
                "Choice 3 is not a choice of question 1")), result);
    }

    @Test
    void submitQuiz_RETURNS_validationFailed_WHEN_questionNotInQuiz() throws Exception {
        var attempts = Stream.concat(allCorrectAttempts().stream(), attempts(9, 1).stream()).toList();
        when(quizRepo.findWithQuestionsById(0)).thenReturn(Optional.of(quizWithTwoQuestions()));
        runTransactionCallbacks();

        var result = quizService.submitQuiz(new SubmittedQuizDto(0, attempts), user);

        assertEquals(Result.failure(new Failure(FailureReason.VALIDATION_FAILED,
                "Question 9 is not part of the quiz")), result);
    }

    /**
     * Make sure we don't mask unexpected exceptions
     */
    @Test
    void submitQuiz_THROWS_exception_WHEN_unexpectedConstraintViolation() {
        var submittedQuizDto = new SubmittedQuizDto(0, attempts(1, 1));
        when(transactionTemplate.execute(any()))
                // unexpected constraint violation exception
                .thenThrow(new DataIntegrityViolationException("",
                        new ConstraintViolationException("", null,
                                ConstraintViolationException.ConstraintKind.NOT_NULL, "")));

        assertThrows(DataIntegrityViolationException.class, () ->
                quizService.submitQuiz(submittedQuizDto, user));
    }

    @Test
    void submitQuiz_THROWS_exception_WHEN_unexpectedDataIntegrityException() {
        var submittedQuizDto = new SubmittedQuizDto(0, attempts(1, 1));
        when(transactionTemplate.execute(any()))
                // unexpected data integrity exception (no constraint violation)
                .thenThrow(new DataIntegrityViolationException("", null));

        assertThrows(DataIntegrityViolationException.class, () ->
                quizService.submitQuiz(submittedQuizDto, user));
    }

    @Test
    void submitQuiz_THROWS_exception_WHEN_unexpectedUniqueConstraintViolated() {
        var submittedQuizDto = new SubmittedQuizDto(0, attempts(1, 1));
        when(transactionTemplate.execute(any()))
                .thenThrow(new DataIntegrityViolationException("",
                        new ConstraintViolationException("", null,
                                ConstraintViolationException.ConstraintKind.UNIQUE, "some_other_key")));

        assertThrows(DataIntegrityViolationException.class, () ->
                quizService.submitQuiz(submittedQuizDto, user));
    }
}
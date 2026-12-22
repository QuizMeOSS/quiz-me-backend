package com.quizme.services;

import com.quizme.aspects.Idempotent;
import com.quizme.dto.NewQuestionDto;
import com.quizme.dto.QuestionChoiceDto;
import com.quizme.dto.QuestionDto;
import com.quizme.dto.QuestionSearchPageDto;
import com.quizme.dto.SearchQuestionsDto;
import com.quizme.entities.Category;
import com.quizme.entities.Question;
import com.quizme.entities.QuestionChoice;
import com.quizme.entities.User;
import com.quizme.exceptionhandler.result.Failure;
import com.quizme.exceptionhandler.result.FailureReason;
import com.quizme.exceptionhandler.result.Result;
import com.quizme.repos.QuestionChoiceRepo;
import com.quizme.repos.QuestionRepo;
import org.hibernate.exception.ConstraintViolationException;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class QuestionService {

    private static final int SEARCH_PAGE_SIZE = 20;
    private static final int MAX_AI_GENERATED_CHOICES = 10;

    private final QuestionRepo questionRepo;
    private final CategoryService categoryService;
    private final QuestionChoiceRepo questionChoiceRepo;
    private final TransactionTemplate transactionTemplate;

    public QuestionService(QuestionRepo questionRepo,
                           CategoryService categoryService,
                           QuestionChoiceRepo questionChoiceRepo,
                           TransactionTemplate transactionTemplate) {
        this.questionRepo = questionRepo;
        this.categoryService = categoryService;
        this.questionChoiceRepo = questionChoiceRepo;
        this.transactionTemplate = transactionTemplate;
    }

    @Transactional(readOnly = true)
    public Result<QuestionSearchPageDto> searchQuestions(SearchQuestionsDto requestDto, User user) {
        SearchCursor cursor;
        try {
            cursor = SearchCursor.parse(requestDto.cursor());
        } catch (IllegalArgumentException | DateTimeParseException e) {
            return Result.failure(new Failure(FailureReason.VALIDATION_FAILED, "Invalid question search cursor"));
        }

        var categoryIds = requestDto.categoryIds();
        var choiceCount = requestDto.choiceCount();
        var query = requestDto.q();
        var filterCategories = !categoryIds.isEmpty();
        var sort = Sort.by(requestDto.direction(), "createdAt", "id");
        var maxRows = SEARCH_PAGE_SIZE + 1;
        var ascending = requestDto.direction().isAscending();
        // First page: start just outside the range of real rows
        var cursorDate = cursor.createdAt() != null
                ? cursor.createdAt()
                : ascending ? LocalDateTime.of(1, 1, 1, 0, 0)
                : LocalDateTime.of(9999, 12, 31, 23, 59, 59);
        long cursorId = cursor.id() != null
                ? cursor.id()
                : ascending ? 0L : Long.MAX_VALUE;
        // Limit question IDs before fetching the to-many associations so pagination stays in the database.
        var positions = ascending
                ? questionRepo.searchPositionsAscending(user, query, choiceCount, categoryIds,
                filterCategories, cursorDate, cursorId, maxRows)
                : questionRepo.searchPositionsDescending(user, query, choiceCount, categoryIds,
                filterCategories, cursorDate, cursorId, maxRows);
        if (positions.isEmpty()) {
            return Result.success(new QuestionSearchPageDto(List.of(), null));
        }

        var end = Math.min(positions.size(), SEARCH_PAGE_SIZE);
        var ids = positions.subList(0, end).stream().map(QuestionRepo.SearchPosition::getId).toList();
        var questions = questionRepo.findAllWithChoicesByUserAndIdIn(user, ids, sort)
                .stream()
                .map(QuestionDto::fromEntity)
                .toList();

        String nextCursor = null;
        if (positions.size() > end) {
            var last = positions.get(end - 1);
            nextCursor = last.getCreatedAt() + "_" + last.getId();
        }
        return Result.success(new QuestionSearchPageDto(questions, nextCursor));
    }

    private record SearchCursor(LocalDateTime createdAt, Long id) {
        private static SearchCursor parse(String token) {
            if (token == null || token.isEmpty()) {
                return new SearchCursor(null, null);
            }
            int separator = token.indexOf('_');
            if (separator <= 0 || token.length() > 64) {
                throw new IllegalArgumentException();
            }
            var date = LocalDateTime.parse(token.substring(0, separator));
            long id = Long.parseLong(token.substring(separator + 1));
            if (id <= 0 || date.getYear() < 1 || date.getYear() > 9999) {
                throw new IllegalArgumentException();
            }
            return new SearchCursor(date, id);
        }
    }

    private static boolean isUniqueViolation(DataIntegrityViolationException e) {
        return e.getCause() instanceof ConstraintViolationException constraintViolationException
                && constraintViolationException.getKind().equals(ConstraintViolationException.ConstraintKind.UNIQUE);
    }

    @Idempotent(payload = "requestDto")
    public Result<Question> createQuestion(NewQuestionDto requestDto,
                                           User user, String idempotencyKey) {
        var failure = validate(requestDto);
        if (failure != null) {
            return Result.failure(failure);
        }
        var categories = findCategories(requestDto, user);
        if (categories.failure() != null) {
            return Result.failure(categories.failure());
        }

        var question = new Question(user, requestDto.question(), categories.success(), requestDto.aiGeneratedChoicesCount());
        return saveQuestionOrReturnErrorIfExists(question, requestDto.choices());

    }

    /**
     * Replaces the editable fields of a question. The creation date is left untouched.
     */
    public Result<Question> updateQuestion(long id, NewQuestionDto requestDto, User user) {
        var failure = validate(requestDto);
        if (failure != null) {
            return Result.failure(failure);
        }
        var categories = findCategories(requestDto, user);
        if (categories.failure() != null) {
            return Result.failure(categories.failure());
        }

        try {
            return transactionTemplate.execute(_ -> {
                var question = questionRepo.findByIdAndUser(id, user).orElse(null);
                if (question == null) {
                    return Result.failure(new Failure(FailureReason.NOT_FOUND, "Question not found"));
                }

                question.setQuestion(requestDto.question());
                question.setCategories(categories.success());
                question.setAiGeneratedChoicesCount(requestDto.aiGeneratedChoicesCount());
                // flush now so a duplicate question surfaces here and not at commit
                var savedQuestion = questionRepo.saveAndFlush(question);

                questionChoiceRepo.deleteAllByQuestionId(id);
                var savedChoices = saveQuestionChoices(savedQuestion, requestDto.choices());
                savedQuestion.setChoices(new HashSet<>(savedChoices));

                return Result.success(savedQuestion);
            });
        } catch (DataIntegrityViolationException e) {
            if (isUniqueViolation(e)) {
                return Result.failure(new Failure(FailureReason.ALREADY_EXISTS, "Question already exists"));
            }
            throw e;
        }
    }

    /**
     * Deletes a question of the user. Quizzes that included it are kept, without the question.
     */
    @Transactional
    public Result<Void> deleteQuestion(long id, User user) {
        if (questionRepo.deleteByIdAndUser(id, user) == 0) {
            return Result.failure(new Failure(FailureReason.NOT_FOUND, "Question not found"));
        }
        return Result.success(null);
    }

    /**
     * @return the first problem found in the request, or null if it is valid
     */
    @Nullable
    private Failure validate(NewQuestionDto requestDto) {
        if (requestDto.question().isEmpty()) {
            return new Failure(FailureReason.VALIDATION_FAILED, "Question can't be empty");
        }
        if (requestDto.choices().stream().noneMatch(QuestionChoiceDto::isCorrect)) {
            return new Failure(FailureReason.VALIDATION_FAILED, "Please provide an answer to the question");
        }
        if (requestDto.aiGeneratedChoicesCount() < 0 || requestDto.aiGeneratedChoicesCount() > MAX_AI_GENERATED_CHOICES) {
            return new Failure(FailureReason.VALIDATION_FAILED,
                    "Number of AI generated choices must be between 0 and " + MAX_AI_GENERATED_CHOICES);
        }
        return null;
    }

    private Result<Set<Category>> findCategories(NewQuestionDto requestDto, User user) {
        Set<Category> categories;
        try {
            categories = new HashSet<>(categoryService.getCategoriesByIdsForUser(user, requestDto.categories()));
        } catch (IllegalArgumentException e) {
            return Result.failure(new Failure(FailureReason.VALIDATION_FAILED, e.getMessage()));
        }
        if (categories.isEmpty()) {
            return Result.failure(new Failure(FailureReason.VALIDATION_FAILED, "Question must belong to at least one category"));
        }
        return Result.success(categories);
    }

    @NonNull
    private Result<Question> saveQuestionOrReturnErrorIfExists(Question question, Set<QuestionChoiceDto> choicesDto) {
        try {
            return transactionTemplate.execute(_ -> {
                // Q: why not check if question exists first, then store if it doesn't exist?
                // A: Because this a more generic way to catch any constraint violation.
                // Otherwise, we would need to validate -by code- every constraint before storing.
                // Downside: postgres increments the primary key sequence
                // even if transaction is rolled back, so a primary key is wasted every time
                // a user tries inserting duplicate item. But that's probably ok due to
                // the high range of bigint
                var savedQuestion = questionRepo.save(question);

                var savedChoices = saveQuestionChoices(savedQuestion, choicesDto);
                savedQuestion.setChoices(new HashSet<>(savedChoices));

                return Result.success(savedQuestion);
            });
        } catch (DataIntegrityViolationException e) {
            if (isUniqueViolation(e)) {
                // expected scenario, wrap it in Result
                return Result.failure(
                        new Failure(FailureReason.ALREADY_EXISTS, "Question already exists")
                );
            }
            throw e;
        }
    }

    @NonNull
    private List<QuestionChoice> saveQuestionChoices(Question question, Set<QuestionChoiceDto> choicesDto) {
        Set<QuestionChoice> choices = new HashSet<>();
        short choiceId = 1;
        // keep the order of choices the client chose
        var ordered = choicesDto.stream().sorted(Comparator.comparingInt(QuestionChoiceDto::id)).toList();
        for (QuestionChoiceDto choiceDto : ordered) {
            choices.add(new QuestionChoice(question.getId(), choiceId++, choiceDto.choice(), choiceDto.isCorrect()));
        }
        return questionChoiceRepo.saveAll(choices);
    }
}

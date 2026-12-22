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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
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

    @Idempotent(payload = "requestDto")
    public Result<Question> createQuestion(NewQuestionDto requestDto,
                                           User user, String idempotencyKey) {
        if (requestDto.question().isEmpty()) {
            return Result.failure(new Failure(FailureReason.VALIDATION_FAILED, "Question can't be empty"));
        }
        if (requestDto.choices().stream().noneMatch(QuestionChoiceDto::isCorrect)) {
            return Result.failure(new Failure(FailureReason.VALIDATION_FAILED, "Please provide an answer to the question"));
        }
        if (requestDto.aiGeneratedChoicesCount() < 0 || requestDto.aiGeneratedChoicesCount() > MAX_AI_GENERATED_CHOICES) {
            return Result.failure(new Failure(FailureReason.VALIDATION_FAILED,
                    "Number of AI generated choices must be between 0 and " + MAX_AI_GENERATED_CHOICES));
        }
        Set<Category> categories;
        try {
            categories = new HashSet<>(categoryService.getCategoriesByIdsForUser(user, requestDto.categories()));
        } catch (IllegalArgumentException e) {
            return Result.failure(new Failure(FailureReason.VALIDATION_FAILED, e.getMessage()));
        }
        if (categories.isEmpty()) {
            return Result.failure(new Failure(FailureReason.VALIDATION_FAILED, "Question must belong to at least one category"));
        }

        var question = new Question(user, requestDto.question(), categories, requestDto.aiGeneratedChoicesCount());
        return saveQuestionOrReturnErrorIfExists(question, requestDto.choices());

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
            if (e.getCause() instanceof ConstraintViolationException constraintViolationException
                    && constraintViolationException.getKind().equals(ConstraintViolationException.ConstraintKind.UNIQUE)) {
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
        for (QuestionChoiceDto choiceDto : choicesDto) {
            choices.add(new QuestionChoice(question.getId(), choiceId++, choiceDto.choice(), choiceDto.isCorrect()));
        }
        return questionChoiceRepo.saveAll(choices);
    }
}

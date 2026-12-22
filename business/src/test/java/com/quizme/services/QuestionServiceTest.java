package com.quizme.services;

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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuestionServiceTest {
    @Mock
    private QuestionRepo questionRepo;

    @Mock
    private CategoryService categoryService;

    @Mock
    private QuestionChoiceRepo questionChoiceRepo;

    @Mock
    private TransactionTemplate transactionTemplate;

    @InjectMocks
    private QuestionService questionService;

    // default choice
    private final QuestionChoiceDto choice = new QuestionChoiceDto(1, "c", true);

    /**
     * User can't have duplicate questions (case-insensitive).
     */
    @Test
    void createQuestion_returnsFailure_whenQuestionExists() {
        when(categoryService.getCategoriesByIdsForUser(any(), any()))
                .thenReturn(List.of(new Category(1, "C1")));
        when(transactionTemplate.execute(any()))
                .thenThrow(new DataIntegrityViolationException("dup", new ConstraintViolationException(
                        "duplicate",
                        null,
                        ConstraintViolationException.ConstraintKind.UNIQUE,
                        "question_unique_constraint"
                )));
        var result = questionService.createQuestion(new NewQuestionDto("q", Set.of(choice), Set.of()), mock(User.class), "k");

        assertEquals(Result.failure(new Failure(FailureReason.ALREADY_EXISTS,
                "Question already exists")), result);
    }

    @Test
    void createQuestion_returnsSuccess_whenUniqueQuestion() {
        when(questionRepo.save(any())).thenAnswer(i -> i.getArguments()[0]);
        when(questionChoiceRepo.saveAll(any()))
                .thenAnswer(i -> new ArrayList<>((Set) i.getArguments()[0]));
        when(transactionTemplate.execute(any()))
                .thenAnswer(invocation -> {
                    TransactionCallback<?> callback = invocation.getArgument(0);
                    return callback.doInTransaction(null);
                });
        var user = new User("email", "username");
        var category = new Category(user.getId(), "C1");
        when(categoryService.getCategoriesByIdsForUser(any(), any()))
                .thenReturn(List.of(category));

        var result = questionService.createQuestion(new NewQuestionDto("q", Set.of(choice), Set.of()), user, "k");

        assertEquals("q", result.success().getQuestion());
        assertEquals(Set.of(category), result.success().getCategories());
        assertNotNull(result.success().getCreatedAt());
        assertEquals("c", result.success().getChoices().iterator().next().getChoice());
        assertTrue(result.success().getChoices().iterator().next().isCorrect());
    }

    @Test
    void createQuestion_returnsSuccess_whenUniqueQuestionWithMultipleChoices() {
        when(questionRepo.save(any())).thenAnswer(i -> i.getArguments()[0]);
        when(questionChoiceRepo.saveAll(any()))
                .thenAnswer(i -> new ArrayList<>((Set) i.getArguments()[0]));
        when(transactionTemplate.execute(any()))
                .thenAnswer(invocation -> {
                    TransactionCallback<?> callback = invocation.getArgument(0);
                    return callback.doInTransaction(null);
                });
        var user = new User("email", "username");
        var category = new Category(user.getId(), "C1");
        when(categoryService.getCategoriesByIdsForUser(any(), any()))
                .thenReturn(List.of(category));

        var choice2 = new QuestionChoiceDto(2, "choice2", false);
        var result = questionService.createQuestion(new NewQuestionDto("q", Set.of(choice, choice2), Set.of()), user, "k");

        assertEquals("q", result.success().getQuestion());
        assertEquals(Set.of(category), result.success().getCategories());
        assertNotNull(result.success().getCreatedAt());
        assertThat(result.success().getChoices())
                .extracting(QuestionChoice::getChoice, QuestionChoice::isCorrect)
                .containsExactlyInAnyOrder(
                        tuple("c", true),
                        tuple("choice2", false)
                );
    }

    @Test
    void createQuestion_keepsChoicesOrderingReceivedFromFrontend() {
        when(questionRepo.save(any())).thenAnswer(i -> i.getArguments()[0]);
        when(questionChoiceRepo.saveAll(any()))
                .thenAnswer(i -> new ArrayList<>((Set) i.getArguments()[0]));
        when(transactionTemplate.execute(any()))
                .thenAnswer(invocation -> ((TransactionCallback<?>) invocation.getArgument(0)).doInTransaction(null));
        when(categoryService.getCategoriesByIdsForUser(any(), any())).thenReturn(List.of(new Category(1, "C1")));
        var choices = Set.of(new QuestionChoiceDto(3, "third", false), new QuestionChoiceDto(1, "first", true),
                new QuestionChoiceDto(2, "second", false));

        var result = questionService.createQuestion(new NewQuestionDto("q", choices, Set.of(1L)),
                new User("email", "username"), "k");

        assertThat(result.success().getChoices())
                .extracting(c -> c.getId().getChoiceId(), QuestionChoice::getChoice)
                .containsExactlyInAnyOrder(tuple((short) 1, "first"), tuple((short) 2, "second"),
                        tuple((short) 3, "third"));
    }

    @Test
    void updateQuestion_replacesEditableFieldsAndChoices_keepingCreationDate() {
        var user = new User("email", "username");
        var category = new Category(user.getId(), "C1");
        var existing = new Question(user, "old", Set.of(), 0);
        var createdAt = existing.getCreatedAt();
        when(categoryService.getCategoriesByIdsForUser(any(), any())).thenReturn(List.of(category));
        when(transactionTemplate.execute(any()))
                .thenAnswer(invocation -> ((TransactionCallback<?>) invocation.getArgument(0)).doInTransaction(null));
        when(questionRepo.findByIdAndUser(5L, user)).thenReturn(Optional.of(existing));
        when(questionRepo.saveAndFlush(any())).thenAnswer(i -> i.getArguments()[0]);
        when(questionChoiceRepo.saveAll(any())).thenAnswer(i -> new ArrayList<>((Set) i.getArguments()[0]));

        var result = questionService.updateQuestion(5L, new NewQuestionDto("new", Set.of(choice), Set.of(1L), 3), user);

        verify(questionChoiceRepo).deleteAllByQuestionId(5L);
        assertEquals("new", result.success().getQuestion());
        assertEquals(Set.of(category), result.success().getCategories());
        assertEquals(3, result.success().getAiGeneratedChoicesCount());
        assertEquals(createdAt, result.success().getCreatedAt());
        assertThat(result.success().getChoices())
                .extracting(QuestionChoice::getChoice, QuestionChoice::isCorrect)
                .containsExactly(tuple("c", true));
    }

    @Test
    void updateQuestion_returnsNotFound_whenQuestionIsNotTheUsers() {
        var user = new User("email", "username");
        when(categoryService.getCategoriesByIdsForUser(any(), any())).thenReturn(List.of(new Category(1, "C1")));
        when(transactionTemplate.execute(any()))
                .thenAnswer(invocation -> ((TransactionCallback<?>) invocation.getArgument(0)).doInTransaction(null));
        when(questionRepo.findByIdAndUser(5L, user)).thenReturn(Optional.empty());

        var result = questionService.updateQuestion(5L, new NewQuestionDto("q", Set.of(choice), Set.of(1L)), user);

        assertEquals(Result.failure(new Failure(FailureReason.NOT_FOUND, "Question not found")), result);
        verifyNoInteractions(questionChoiceRepo);
    }

    @Test
    void updateQuestion_returnsFailure_whenQuestionTextExists() {
        when(categoryService.getCategoriesByIdsForUser(any(), any())).thenReturn(List.of(new Category(1, "C1")));
        when(transactionTemplate.execute(any()))
                .thenThrow(new DataIntegrityViolationException("dup", new ConstraintViolationException(
                        "duplicate", null, ConstraintViolationException.ConstraintKind.UNIQUE, "user_question")));

        var result = questionService.updateQuestion(5L, new NewQuestionDto("q", Set.of(choice), Set.of(1L)),
                mock(User.class));

        assertEquals(Result.failure(new Failure(FailureReason.ALREADY_EXISTS, "Question already exists")), result);
    }

    @Test
    void updateQuestion_returnsFailure_whenNoCategoryProvided() {
        var result = questionService.updateQuestion(5L, new NewQuestionDto("q", Set.of(choice), Set.of()),
                mock(User.class));

        assertEquals(Result.failure(new Failure(FailureReason.VALIDATION_FAILED,
                "Question must belong to at least one category")), result);
        verifyNoInteractions(transactionTemplate);
    }

    @Test
    void deleteQuestion_returnsSuccess_whenDeleted() {
        var user = mock(User.class);
        when(questionRepo.deleteByIdAndUser(5L, user)).thenReturn(1L);

        assertEquals(Result.success(null), questionService.deleteQuestion(5L, user));
    }

    @Test
    void deleteQuestion_returnsNotFound_whenNothingDeleted() {
        var user = mock(User.class);
        when(questionRepo.deleteByIdAndUser(5L, user)).thenReturn(0L);

        assertEquals(Result.failure(new Failure(FailureReason.NOT_FOUND, "Question not found")),
                questionService.deleteQuestion(5L, user));
    }

    @Test
    void createQuestion_storesAiGeneratedChoicesCount_withoutAddingChoices() {
        when(questionRepo.save(any())).thenAnswer(i -> i.getArguments()[0]);
        when(questionChoiceRepo.saveAll(any()))
                .thenAnswer(i -> new ArrayList<>((Set) i.getArguments()[0]));
        when(transactionTemplate.execute(any()))
                .thenAnswer(invocation -> {
                    TransactionCallback<?> callback = invocation.getArgument(0);
                    return callback.doInTransaction(null);
                });
        var user = new User("email", "username");
        when(categoryService.getCategoriesByIdsForUser(any(), any()))
                .thenReturn(List.of(new Category(user.getId(), "C1")));

        var result = questionService.createQuestion(new NewQuestionDto("q", Set.of(choice), Set.of(), 2), user, "k");

        assertEquals(2, result.success().getAiGeneratedChoicesCount());
        assertThat(result.success().getChoices())
                .extracting(QuestionChoice::getChoice, QuestionChoice::isCorrect)
                .containsExactly(tuple("c", true));
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 11})
    void createQuestion_returnsFailure_whenAiGeneratedChoicesCountOutOfRange(int count) {
        var result = questionService.createQuestion(new NewQuestionDto("q", Set.of(choice), Set.of(), count),
                mock(User.class), "k");

        assertEquals(Result.failure(new Failure(FailureReason.VALIDATION_FAILED,
                "Number of AI generated choices must be between 0 and 10")), result);
    }

    @Test
    void createQuestion_propagatesException_whenUnexpectedConstraintViolation() {
        var user = new User("email", "username");
        var category = new Category(user.getId(), "C1");
        when(categoryService.getCategoriesByIdsForUser(any(), any()))
                .thenReturn(List.of(category));
        when(transactionTemplate.execute(any()))
                .thenThrow(new DataIntegrityViolationException("",
                        // not the expected unique constraint violation
                        new ConstraintViolationException("", null, ConstraintViolationException.ConstraintKind.NOT_NULL, "")));

        assertThrows(DataIntegrityViolationException.class, () ->
                questionService.createQuestion(new NewQuestionDto("q", Set.of(choice), Set.of()), mock(User.class), "k")
        );
    }

    @Test
    void createCategory_propagatesException_whenUnexpectedExceptionWhileSaving() {
        var user = new User("email", "username");
        var category = new Category(user.getId(), "C1");
        when(categoryService.getCategoriesByIdsForUser(any(), any()))
                .thenReturn(List.of(category));
        when(transactionTemplate.execute(any()))
                .thenThrow(new DataIntegrityViolationException(""));

        assertThrows(DataIntegrityViolationException.class, () ->
                questionService.createQuestion(new NewQuestionDto("q", Set.of(choice), Set.of()), mock(User.class), "k")
        );
    }

    @Test
    void createQuestion_returnsFailure_whenEmptyQuestion() {

        var result = questionService.createQuestion(new NewQuestionDto("", Set.of(choice), Set.of()), mock(User.class), "k");

        assertEquals(Result.failure(new Failure(FailureReason.VALIDATION_FAILED,
                "Question can't be empty")), result);
    }

    @Test
    void createQuestion_returnsFailure_whenNoAnswer() {

        var result = questionService.createQuestion(new NewQuestionDto("q", Set.of(), Set.of()), mock(User.class), "k");

        assertEquals(Result.failure(new Failure(FailureReason.VALIDATION_FAILED,
                "Please provide an answer to the question")), result);
    }

    @Test
    void createQuestion_returnsFailure_whenNoCategoryProvided() {

        var result = questionService.createQuestion(new NewQuestionDto("q", Set.of(choice), Set.of()), mock(User.class), "k");

        assertEquals(Result.failure(new Failure(FailureReason.VALIDATION_FAILED,
                "Question must belong to at least one category")), result);
    }

    @Test
    void createQuestion_returnsFailure_whenNonExistentCategoryProvided() {
        when(categoryService.getCategoriesByIdsForUser(any(), any()))
                .thenReturn(Collections.emptyList()); // simulate category doesn't exist
        var result = questionService.createQuestion(new NewQuestionDto("q", Set.of(choice),
                Set.of(1L)), mock(User.class), "k");

        assertEquals(Result.failure(new Failure(FailureReason.VALIDATION_FAILED,
                "Question must belong to at least one category")), result);
    }

    @Test
    void createQuestion_returnsFailure_whenCategoryDoesntBelongToUser() {
        when(categoryService.getCategoriesByIdsForUser(any(), any()))
                .thenThrow(new IllegalArgumentException("EX MESSAGE")); // simulate one or more categories don't belong to user
        var result = questionService.createQuestion(new NewQuestionDto("q", Set.of(choice),
                Set.of(1L, 2L)), mock(User.class), "k");

        assertEquals(Result.failure(new Failure(FailureReason.VALIDATION_FAILED,
                "EX MESSAGE")), result);
    }

    @Test
    void searchQuestions_returnsEmptyPage_whenNoQuestionsMatch() {
        var user = new User("email", "username");
        var requestDto = new SearchQuestionsDto("", null, Set.of(), Sort.Direction.DESC, null);
        when(questionRepo.searchPositionsDescending(user, "", null, Set.of(), false,
                LocalDateTime.of(9999, 12, 31, 23, 59, 59), Long.MAX_VALUE, 21))
                .thenReturn(List.of());

        var result = questionService.searchQuestions(requestDto, user);

        assertEquals(Result.success(new QuestionSearchPageDto(List.of(), null)), result);
        // no need to find choices since they are no questions
        verify(questionRepo, never()).findAllWithChoicesByUserAndIdIn(any(), any(), any());
    }

    /**
     * Given 20 questions with the same creation timestamp, return all 20 in descending ID order.
     * If there is a 21st match, leave it for the next page and use the 20th question as the cursor.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void searchQuestions_returnsNextCursor_onlyWhenMoreQuestionsMatch(boolean hasMoreQuestions) {
        var user = new User("email", "username");
        var createdAt = LocalDateTime.of(2026, 1, 1, 12, 0, 0, 123_456_000);
        var ids = LongStream.iterate(21, id -> id - 1).limit(20).boxed().toList();
        var positions = new ArrayList<QuestionRepo.SearchPosition>();
        ids.forEach(id -> positions.add(new SearchPosition(id, createdAt)));
        if (hasMoreQuestions) {
            positions.add(new SearchPosition(1L, createdAt));
        }
        var questions = ids.stream()
                .map(id -> mockQuestion(id, "Question " + id, Set.of(), Set.of(), createdAt))
                .toList();
        when(questionRepo.searchPositionsDescending(user, "", null, Set.of(), false,
                LocalDateTime.of(9999, 12, 31, 23, 59, 59), Long.MAX_VALUE, 21))
                .thenReturn(positions);
        when(questionRepo.findAllWithChoicesByUserAndIdIn(user, ids, Sort.by(Sort.Direction.DESC, "createdAt", "id")))
                .thenReturn(questions);

        var result = questionService.searchQuestions(
                new SearchQuestionsDto("", null, Set.of(), Sort.Direction.DESC, null), user);

        assertThat(result.success().questions()).extracting(QuestionDto::id).containsExactlyElementsOf(ids);
        assertEquals(hasMoreQuestions ? "2026-01-01T12:00:00.123456_2" : null, result.success().nextCursor());
    }

    /**
     * Without a cursor, start an ascending search at the earliest timestamp and ID zero
     * so the first matching question is included.
     */
    @Test
    void searchQuestions_returnsFirstPage_whenAscendingWithoutCursor() {
        var user = new User("email", "username");
        var createdAt = LocalDateTime.of(2026, 1, 1, 12, 0);
        var question = mockQuestion(1L, "First question", Set.of(), Set.of(), createdAt);
        var requestDto = new SearchQuestionsDto("", null, Set.of(), Sort.Direction.ASC, null);
        when(questionRepo.searchPositionsAscending(user, "", null, Set.of(), false,
                LocalDateTime.of(1, 1, 1, 0, 0), 0L, 21))
                .thenReturn(List.of(new SearchPosition(1L, createdAt)));
        when(questionRepo.findAllWithChoicesByUserAndIdIn(user, List.of(1L), Sort.by(Sort.Direction.ASC, "createdAt", "id")))
                .thenReturn(List.of(question));

        var result = questionService.searchQuestions(requestDto, user);

        var expected = new QuestionDto(1L, "First question", Set.of(), Set.of(), createdAt);
        assertEquals(Result.success(new QuestionSearchPageDto(List.of(expected), null)), result);
    }

    /**
     * Continue an ascending search after a cursor when the next match has the same creation
     * timestamp but a higher ID. Keep the text, choice-count, and category filters, and return
     * the remaining question with its choices and category but no next cursor.
     */
    @Test
    void searchQuestions_returnsMatchingQuestions_whenContinuingAscendingSearch() {
        var user = new User("email", "username");
        var createdAt = LocalDateTime.of(2026, 1, 1, 12, 0, 0, 123_456_000);
        var category = mock(Category.class);
        when(category.getId()).thenReturn(1L);
        var question = mockQuestion(8L, "Matching question", Set.of(category),
                Set.of(new QuestionChoice(8L, (short) 1, "c", true)), createdAt);
        var requestDto = new SearchQuestionsDto("match", 1, Set.of(1L), Sort.Direction.ASC,
                "2026-01-01T12:00:00.123456_7");
        when(questionRepo.searchPositionsAscending(user, "match", 1, Set.of(1L), true, createdAt, 7L, 21))
                .thenReturn(List.of(new SearchPosition(8L, createdAt)));
        when(questionRepo.findAllWithChoicesByUserAndIdIn(user, List.of(8L), Sort.by(Sort.Direction.ASC, "createdAt", "id")))
                .thenReturn(List.of(question));

        var result = questionService.searchQuestions(requestDto, user);

        var expected = new QuestionDto(8L, "Matching question", Set.of(choice), Set.of(1L), createdAt);
        assertEquals(Result.success(new QuestionSearchPageDto(List.of(expected), null)), result);
    }

    /**
     * Continue a descending search when the only remaining match shares the cursor's creation
     * timestamp but has a lower ID. Return that question without another cursor.
     */
    @Test
    void searchQuestions_returnsMatchingQuestions_whenContinuingDescendingSearch() {
        var user = new User("email", "username");
        var createdAt = LocalDateTime.of(2026, 1, 1, 12, 0, 0, 123_456_000);
        var question = mockQuestion(7L, "Matching question", Set.of(),
                Set.of(new QuestionChoice(7L, (short) 1, "c", true)), createdAt);
        var requestDto = new SearchQuestionsDto("match", null, Set.of(), Sort.Direction.DESC,
                "2026-01-01T12:00:00.123456_8");
        when(questionRepo.searchPositionsDescending(user, "match", null, Set.of(), false, createdAt, 8L, 21))
                .thenReturn(List.of(new SearchPosition(7L, createdAt)));
        when(questionRepo.findAllWithChoicesByUserAndIdIn(user, List.of(7L), Sort.by(Sort.Direction.DESC, "createdAt", "id")))
                .thenReturn(List.of(question));

        var result = questionService.searchQuestions(requestDto, user);

        var expected = new QuestionDto(7L, "Matching question", Set.of(choice), Set.of(), createdAt);
        assertEquals(Result.success(new QuestionSearchPageDto(List.of(expected), null)), result);
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid", "invalid-date_7", "2026-01-01T12:00_invalid-id", "2026-01-01T12:00_0"})
    void searchQuestions_returnsFailure_whenCursorIsInvalid(String cursor) {
        var requestDto = new SearchQuestionsDto("", null, Set.of(), Sort.Direction.DESC, cursor);

        var result = questionService.searchQuestions(requestDto, mock(User.class));

        assertEquals(Result.failure(new Failure(FailureReason.VALIDATION_FAILED,
                "Invalid question search cursor")), result);
        verifyNoInteractions(questionRepo);
    }

    private Question mockQuestion(long id, String text, Set<Category> categories,
                                  Set<QuestionChoice> choices, LocalDateTime createdAt) {
        var question = mock(Question.class);
        when(question.getId()).thenReturn(id);
        when(question.getQuestion()).thenReturn(text);
        when(question.getCategories()).thenReturn(categories);
        when(question.getChoices()).thenReturn(choices);
        when(question.getCreatedAt()).thenReturn(createdAt);
        return question;
    }

    private record SearchPosition(long id, LocalDateTime createdAt) implements QuestionRepo.SearchPosition {
        @Override
        public Long getId() {
            return id;
        }

        @Override
        public LocalDateTime getCreatedAt() {
            return createdAt;
        }
    }
}
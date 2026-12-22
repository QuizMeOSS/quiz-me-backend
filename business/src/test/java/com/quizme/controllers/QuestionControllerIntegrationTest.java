package com.quizme.controllers;

import com.quizme.IntegrationTest;
import com.quizme.dto.NewCategoryDto;
import com.quizme.dto.NewQuestionDto;
import com.quizme.dto.QuestionChoiceDto;
import com.quizme.dto.QuestionDto;
import com.quizme.dto.QuestionSearchPageDto;
import com.quizme.entities.User;
import com.quizme.exceptionhandler.ApiError;
import com.quizme.services.CategoryService;
import com.quizme.services.QuestionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class QuestionControllerIntegrationTest extends IntegrationTest {
    @Autowired
    private QuestionService questionService;
    @Autowired
    private CategoryService categoryService;
    private final QuestionChoiceDto choice = new QuestionChoiceDto(1, "c1", true);

    @AfterEach
    @Override
    public void clear() {
        super.clear();
        jdbcTemplate.execute("DELETE FROM questions_categories");
        jdbcTemplate.execute("DELETE FROM categories");
        jdbcTemplate.execute("DELETE FROM questions");
        // reset id sequence
        jdbcTemplate.execute("ALTER TABLE categories ALTER COLUMN id RESTART WITH 1");
        jdbcTemplate.execute("ALTER TABLE questions ALTER COLUMN id RESTART WITH 1");
    }

    @Test
    void searchQuestions_matchesLiteralSubstringInQuestionOrChoiceForCurrentUser() {
        var category = createCategory("Science", user);
        var textMatch = saveQuestion("What is 50%_volume?", user, Set.of(category), Set.of(choice));
        var choiceMatch = saveQuestion("Which concentration is incorrect?", user, Set.of(category),
                Set.of(choice, new QuestionChoiceDto(2, "Nearly 50%_VOLUME", false)));
        saveQuestion("What is 5000 volume?", user, Set.of(category), Set.of(choice));
        var otherUser = userRepo.save(new User("otherEmail", "otherName"));
        var otherCategory = createCategory("Other", otherUser);
        saveQuestion("Another 50%_volume question?", otherUser, Set.of(otherCategory), Set.of(choice));

        var results = search("/api/questions?q={query}", "50%_VoL").questions();

        assertEquals(2, results.size());
        assertEquals(Set.of(textMatch, choiceMatch), Set.of(results.get(0).id(), results.get(1).id()));
        assertTrue(results.stream()
                .anyMatch(dto -> dto.id() == choiceMatch && dto.choices().size() == 2));
    }

    @Test
    void searchQuestions_combinesFiltersAndSortsByCreationDateInBothDirections() {
        var firstCategory = createCategory("Science", user);
        var secondCategory = createCategory("History", user);
        var excludedCategory = createCategory("Other", user);
        var twoChoices = Set.of(choice, new QuestionChoiceDto(2, "c2", false));
        var newest = saveQuestion("Pool: Newest", user, Set.of(secondCategory), twoChoices);
        var oldest = saveQuestion("Pool: Oldest", user, Set.of(firstCategory, secondCategory), twoChoices);
        saveQuestion("Pool: Wrong category", user, Set.of(excludedCategory), twoChoices);
        saveQuestion("Pool: Wrong count", user, Set.of(firstCategory), Set.of(choice));
        saveQuestion("Unrelated question", user, Set.of(firstCategory), twoChoices);
        jdbcTemplate.update("UPDATE questions SET created_at = ? WHERE id = ?",
                LocalDateTime.of(2025, 1, 1, 0, 0), oldest);
        jdbcTemplate.update("UPDATE questions SET created_at = ? WHERE id = ?",
                LocalDateTime.of(2026, 1, 1, 0, 0), newest);

        var path = "/api/questions?q=pool&choiceCount=2&categoryIds={first}&categoryIds={second}";
        assertEquals(List.of(newest, oldest), search(path, firstCategory, secondCategory)
                .questions().stream().map(QuestionDto::id).toList());
        assertEquals(List.of(oldest, newest), search(path + "&direction=ASC", firstCategory, secondCategory)
                .questions().stream().map(QuestionDto::id).toList());
    }

    @ParameterizedTest
    @EnumSource(Sort.Direction.class)
    void searchQuestions_pagesThroughIdenticalCreationDatesInBothDirections(Sort.Direction direction) {
        var ids = new ArrayList<Long>();
        var createdAt = LocalDateTime.of(2026, 1, 1, 0, 0, 0, 123_456_000);
        for (int i = 0; i < 21; i++) {
            ids.add(jdbcTemplate.queryForObject("""
                    INSERT INTO questions (user_id, question, created_at) VALUES (?, ?, ?) RETURNING id
                    """, Long.class, user.getId(), "Paged question " + i, createdAt));
        }
        var expected = direction.isAscending() ? ids : ids.reversed();
        var firstPage = search("/api/questions?direction={direction}", direction);
        assertEquals(expected.subList(0, 20), firstPage.questions().stream().map(QuestionDto::id).toList());
        assertNotNull(firstPage.nextCursor());

        jdbcTemplate.update("DELETE FROM questions WHERE id = ?", expected.get(19));
        var secondPage = search("/api/questions?direction={direction}&cursor={cursor}", direction, firstPage.nextCursor());
        assertEquals(expected.subList(20, 21), secondPage.questions().stream().map(QuestionDto::id).toList());
        assertNull(secondPage.nextCursor());
    }

    @Test
    void searchQuestions_returnsBadRequestForMalformedCursor() {
        restTestClient.get()
                .uri("/api/questions?cursor=not-a-cursor")
                .cookie("access_token", accessToken)
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody(ApiError.class)
                .consumeWith(response -> assertEquals("VALIDATION_FAILED", response.getResponseBody().error()));
    }

    private long createCategory(String name, User owner) {
        return categoryService.createCategory(new NewCategoryDto(name), owner, name).success().id();
    }

    private long saveQuestion(String text, User owner, Set<Long> categories, Set<QuestionChoiceDto> choices) {
        return questionService.createQuestion(new NewQuestionDto(text, choices, categories), owner, text)
                .success().getId();
    }

    private QuestionSearchPageDto search(String path, Object... variables) {
        return restTestClient.get()
                .uri(path, variables)
                .cookie("access_token", accessToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody(QuestionSearchPageDto.class)
                .returnResult()
                .getResponseBody();
    }

    @Test
    void updateQuestion_replacesFieldsAndChoices_withoutChangingCreationDate() {
        var oldCategory = createCategory("Old", user);
        var newCategory = createCategory("New", user);
        var id = saveQuestion("Old text", user, Set.of(oldCategory), Set.of(choice));
        var createdAt = LocalDateTime.of(2025, 1, 1, 0, 0);
        jdbcTemplate.update("UPDATE questions SET created_at = ? WHERE id = ?", createdAt, id);
        var body = new NewQuestionDto("New text",
                Set.of(new QuestionChoiceDto(1, "x", false), new QuestionChoiceDto(2, "y", true)),
                Set.of(newCategory), 4);

        var updated = restTestClient.put()
                .uri("/api/questions/{id}", id)
                .body(body)
                .cookie("access_token", accessToken)
                .exchange()
                .expectStatus().isOk()
                .expectBody(QuestionDto.class)
                .returnResult().getResponseBody();

        assertEquals("New text", updated.question());
        assertEquals(Set.of(newCategory), updated.categories());
        assertEquals(4, updated.aiGeneratedChoicesCount());
        assertEquals(createdAt, updated.createdAt());
        var stored = search("/api/questions?q=new").questions().getFirst();
        assertEquals(body.choices(), stored.choices());
        assertEquals(createdAt, stored.createdAt());
    }

    @Test
    void updateQuestion_returnsHttp409_whenTextBelongsToAnotherQuestion() {
        var category = createCategory("Science", user);
        saveQuestion("First", user, Set.of(category), Set.of(choice));
        var second = saveQuestion("Second", user, Set.of(category), Set.of(choice));

        restTestClient.put()
                .uri("/api/questions/{id}", second)
                .body(new NewQuestionDto("first", Set.of(choice), Set.of(category)))
                .cookie("access_token", accessToken)
                .exchange()
                .expectStatus().isEqualTo(409);
    }

    @Test
    void updateAndDeleteQuestion_returnHttp404_whenQuestionBelongsToAnotherUser() {
        var otherUser = userRepo.save(new User("otherEmail", "otherName"));
        var otherCategory = createCategory("Other", otherUser);
        var id = saveQuestion("Not mine", otherUser, Set.of(otherCategory), Set.of(choice));
        var category = createCategory("Mine", user);

        restTestClient.put()
                .uri("/api/questions/{id}", id)
                .body(new NewQuestionDto("Hijacked", Set.of(choice), Set.of(category)))
                .cookie("access_token", accessToken)
                .exchange()
                .expectStatus().isNotFound();
        restTestClient.delete()
                .uri("/api/questions/{id}", id)
                .cookie("access_token", accessToken)
                .exchange()
                .expectStatus().isNotFound();

        assertEquals("Not mine", jdbcTemplate.queryForObject("SELECT question FROM questions WHERE id = ?",
                String.class, id));
    }

    @Test
    void deleteQuestion_removesQuestionFromQuizzesButKeepsTheQuiz() {
        var category = createCategory("Science", user);
        var id = saveQuestion("Used in a quiz", user, Set.of(category), Set.of(choice));
        var kept = saveQuestion("Stays in the quiz", user, Set.of(category), Set.of(choice));
        var quizId = jdbcTemplate.queryForObject("INSERT INTO quizzes (user_id) VALUES (?) RETURNING id",
                Long.class, user.getId());
        for (var questionId : List.of(id, kept)) {
            jdbcTemplate.update("INSERT INTO quizzes_questions (quiz_id, question_id) VALUES (?, ?)", quizId, questionId);
            jdbcTemplate.update("INSERT INTO quizzes_choices VALUES (?, ?, 1, 'c1', true)", quizId, questionId);
            jdbcTemplate.update("INSERT INTO quizzes_attempts VALUES (?, ?, 1)", quizId, questionId);
        }

        restTestClient.delete()
                .uri("/api/questions/{id}", id)
                .cookie("access_token", accessToken)
                .exchange()
                .expectStatus().isNoContent();

        assertEquals(0, jdbcTemplate.queryForObject("SELECT count(*) FROM questions WHERE id = ?", Integer.class, id));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT count(*) FROM questions_choices WHERE question_id = ?",
                Integer.class, id));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT count(*) FROM quizzes WHERE id = ?", Integer.class, quizId));
        assertEquals(List.of(kept), jdbcTemplate.queryForList(
                "SELECT question_id FROM quizzes_attempts WHERE quiz_id = ?", Long.class, quizId));
        assertEquals(List.of(kept), jdbcTemplate.queryForList(
                "SELECT question_id FROM quizzes_questions WHERE quiz_id = ?", Long.class, quizId));
    }

    @Test
    void createQuestion_questionReturned_whenUniqueQuestion() {
        categoryService.createCategory(new NewCategoryDto("new"), user, "k");
        var requestDto = new NewQuestionDto("newQ", Set.of(choice), Set.of(1L));

        restTestClient.post()
                .uri("/api/questions")
                .body(requestDto)
                .cookie("access_token", accessToken)
                .header("Idempotency-Key", "idk1")
                .exchange()
                .expectBody(QuestionDto.class)
                .consumeWith(question -> {
                    assertEquals(1, question.getResponseBody().id());
                    assertEquals("newQ", question.getResponseBody().question());
                    assertEquals("c1", question.getResponseBody().choices().iterator().next().choice());
                    assertTrue(question.getResponseBody().choices().iterator().next().isCorrect());
                    assertEquals(Set.of(1L), question.getResponseBody().categories());
                    assertNotNull(question.getResponseBody().createdAt());
                });
    }

    @Test
    void createQuestion_returnsHttp409_whenQuestionExists_caseInsensitive() {
        // simulate existing category and question
        categoryService.createCategory(new NewCategoryDto("new"), user, "k");
        questionService.createQuestion(new NewQuestionDto("duplicate question", Set.of(choice), Set.of(1L)), user, "k2");

        restTestClient.post()
                .uri("/api/questions")
                .body(new NewQuestionDto("Duplicate Question", Set.of(choice), Set.of(1L)))
                .cookie("access_token", accessToken)
                .header("Idempotency-Key", "idk1")
                .exchange()
                .expectBody(ApiError.class)
                .consumeWith(error -> {
                    assertEquals(409, error.getResponseBody().status());
                    assertEquals("ALREADY_EXISTS", error.getResponseBody().error());
                    assertEquals("Question already exists", error.getResponseBody().message());
                    assertEquals("/api/questions", error.getResponseBody().path());
                });
    }

    @Test
    void createQuestion_returnsHttp409_whenNoCategoryProvided() {
        restTestClient.post()
                .uri("/api/questions")
                .body(new NewQuestionDto("Question", Set.of(choice), Set.of()))
                .cookie("access_token", accessToken)
                .header("Idempotency-Key", "idk1")
                .exchange()
                .expectBody(ApiError.class)
                .consumeWith(error -> {
                    assertEquals(400, error.getResponseBody().status());
                    assertEquals("VALIDATION_FAILED", error.getResponseBody().error());
                    assertEquals("Question must belong to at least one category", error.getResponseBody().message());
                    assertEquals("/api/questions", error.getResponseBody().path());
                });
    }

    @Test
    void createQuestion_skipsNonExistentCategories() {
        categoryService.createCategory(new NewCategoryDto("Cat1"), user, "k1");
        categoryService.createCategory(new NewCategoryDto("Cat2"), user, "k2");
        var requestDto = new NewQuestionDto("newQ", Set.of(choice), Set.of(1L, 2L, 3L)); // 3 doesn't exist

        restTestClient.post()
                .uri("/api/questions")
                .body(requestDto)
                .cookie("access_token", accessToken)
                .header("Idempotency-Key", "idk1")
                .exchange()
                .expectBody(QuestionDto.class)
                .consumeWith(question -> {
                    assertEquals(1, question.getResponseBody().id());
                    assertEquals("newQ", question.getResponseBody().question());
                    assertEquals("c1", question.getResponseBody().choices().iterator().next().choice());
                    assertTrue(question.getResponseBody().choices().iterator().next().isCorrect());
                    assertEquals(Set.of(1L, 2L), question.getResponseBody().categories()); // only categories 1,2 linked
                    assertNotNull(question.getResponseBody().createdAt());
                });
    }

    @Test
    void createQuestion_skipsCategoriesBelongingToOtherUser() {
        var otherUser = userRepo.save(new User("otherEmail", "otherName"));
        categoryService.createCategory(new NewCategoryDto("Cat1"), user, "k1");
        // should be skipped
        categoryService.createCategory(new NewCategoryDto("Cat2"), otherUser, "k2");
        var requestDto = new NewQuestionDto("newQ", Set.of(choice), Set.of(1L, 2L));

        restTestClient.post()
                .uri("/api/questions")
                .body(requestDto)
                .cookie("access_token", accessToken)
                .header("Idempotency-Key", "idk1")
                .exchange()
                .expectBody(QuestionDto.class)
                .consumeWith(question -> {
                    assertEquals(1, question.getResponseBody().id());
                    assertEquals("newQ", question.getResponseBody().question());
                    assertEquals("c1", question.getResponseBody().choices().iterator().next().choice());
                    assertTrue(question.getResponseBody().choices().iterator().next().isCorrect());
                    assertEquals(Set.of(1L), question.getResponseBody().categories()); // category 2 skipped
                    assertNotNull(question.getResponseBody().createdAt());
                });
    }
}
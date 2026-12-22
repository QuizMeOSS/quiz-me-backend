package com.quizme.controllers;

import com.quizme.auth.TokenToUserFilter;
import com.quizme.dto.NewQuestionDto;
import com.quizme.dto.QuestionDto;
import com.quizme.dto.QuestionSearchPageDto;
import com.quizme.dto.SearchQuestionsDto;
import com.quizme.entities.Category;
import com.quizme.entities.Question;
import com.quizme.entities.User;
import com.quizme.exceptionhandler.ApiError;
import com.quizme.exceptionhandler.result.Failure;
import com.quizme.exceptionhandler.result.FailureReason;
import com.quizme.exceptionhandler.result.Result;
import com.quizme.mappers.ResultToResponseEntityMapper;
import com.quizme.repos.UserRepo;
import com.quizme.services.QuestionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.domain.Sort;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.RestTestClient;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@WebMvcTest(controllers = QuestionController.class,
        excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = TokenToUserFilter.class))
@AutoConfigureRestTestClient
@AutoConfigureMockMvc(addFilters = false) // disables Spring Security filters, this is just unit testing
class QuestionControllerTest {
    @Autowired
    private RestTestClient restTestClient;
    @MockitoBean
    private ResultToResponseEntityMapper mapper;
    @MockitoBean
    private UserRepo userRepo;
    @MockitoBean
    private QuestionService questionService;

    @Test
    @WithMockUser(username = "user@email.com")
    void searchQuestions_bindsFiltersAndReturnsQuestionsForAuthenticatedUser() {
        var user = new User("user@email.com", "user");
        var question = new QuestionDto(1, "Pool question", Set.of(), Set.of(3L), LocalDateTime.now());
        var page = new QuestionSearchPageDto(List.of(question), "next-page");
        var result = Result.success(page);
        when(userRepo.findByEmail("user@email.com")).thenReturn(Optional.of(user));
        when(questionService.searchQuestions(new SearchQuestionsDto("50%_vol", 2, Set.of(3L, 7L),
                Sort.Direction.ASC, "previous-page"), user))
                .thenReturn(result);

        restTestClient.get()
                .uri("/api/questions?q={query}&choiceCount=2&categoryIds=3&categoryIds=7&direction=ASC&cursor=previous-page",
                        "50%_vol")
                .exchange()
                .expectStatus().isOk()
                .expectBody(QuestionSearchPageDto.class)
                .consumeWith(response -> assertEquals(page, response.getResponseBody()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/questions", "/api/questions?q=&choiceCount=&categoryIds=&direction="})
    @WithMockUser(username = "user@email.com")
    void searchQuestions_defaultsToUnfilteredNewestFirst(String uri) {
        var user = new User("user@email.com", "user");
        var page = new QuestionSearchPageDto(List.of(), null);
        when(userRepo.findByEmail("user@email.com")).thenReturn(Optional.of(user));
        when(questionService.searchQuestions(new SearchQuestionsDto("", null, Set.of(), Sort.Direction.DESC, null), user))
                .thenReturn(Result.success(page));

        restTestClient.get()
                .uri(uri)
                .exchange()
                .expectStatus().isOk()
                .expectBody(QuestionSearchPageDto.class)
                .consumeWith(response -> assertEquals(page, response.getResponseBody()));
    }

    @Test
    @WithMockUser(username = "user@email.com")
    void searchQuestions_failureIsMappedToApiError() {
        var user = new User("user@email.com", "user");
        var failure = new Failure(FailureReason.VALIDATION_FAILED, "Invalid question search cursor");
        var result = Result.<QuestionSearchPageDto>failure(failure);
        when(userRepo.findByEmail("user@email.com")).thenReturn(Optional.of(user));
        when(questionService.searchQuestions(new SearchQuestionsDto("", null, Set.of(), Sort.Direction.DESC, "invalid"), user))
                .thenReturn(result);
        when(mapper.map(result, "/api/questions")).thenCallRealMethod();

        restTestClient.get()
                .uri("/api/questions?cursor=invalid")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody(ApiError.class)
                .consumeWith(response -> assertEquals(
                        new ApiError(400, "VALIDATION_FAILED", failure.message(), "/api/questions"),
                        response.getResponseBody()));
    }

    @Test
    @WithMockUser(username = "user@email.com")
    void createQuestion_happyScenario() {
        var user = new User("e", "u");
        Result<Question> result = Result.success(new Question(user,
                "q",
                Set.of(new Category(user.getId(), "c1"))));
        when(questionService.createQuestion(any(), any(), any())).thenReturn(result);
        when(userRepo.findByEmail(any())).thenReturn(Optional.of(mock(User.class)));

        restTestClient.post()
                .uri("/api/questions")
                .body(new NewQuestionDto("", Set.of(), Set.of()))
                .exchange()
                .expectBody(QuestionDto.class)
                .consumeWith(question -> {
                    assertEquals(0, question.getResponseBody().id()); // id is set by database, so here we get 0
                    assertEquals("q", question.getResponseBody().question());
                    assertEquals(Set.of(0L), question.getResponseBody().categories()); // id is set by database, so here we get 0
                    assertNotNull(question.getResponseBody().createdAt());
                });
    }

    @Test
    @WithMockUser(username = "user@email.com")
    void createQuestion_failureIsMappedToApiError() {
        Result<Question> result = Result.failure(new Failure(FailureReason.ALREADY_EXISTS, "exists"));
        when(questionService.createQuestion(any(), any(), any())).thenReturn(result);
        when(userRepo.findByEmail(any())).thenReturn(Optional.of(mock(User.class)));

        restTestClient.post()
                .uri("/api/questions")
                .body(new NewQuestionDto("", Set.of(), Set.of()))
                .exchange();

        // verify the mapper was invoked to map the response to ApiError
        verify(mapper).map(result, "/api/questions");
    }

    @Test
    @WithMockUser(username = "user@email.com")
    void updateQuestion_returnsUpdatedQuestion() {
        var user = new User("user@email.com", "u");
        var body = new NewQuestionDto("q", Set.of(), Set.of(1L));
        when(userRepo.findByEmail("user@email.com")).thenReturn(Optional.of(user));
        when(questionService.updateQuestion(7L, body, user))
                .thenReturn(Result.success(new Question(user, "q", Set.of(new Category(user.getId(), "c1")))));

        restTestClient.put()
                .uri("/api/questions/7")
                .body(body)
                .exchange()
                .expectStatus().isOk()
                .expectBody(QuestionDto.class)
                .consumeWith(response -> assertEquals("q", response.getResponseBody().question()));
    }

    @Test
    @WithMockUser(username = "user@email.com")
    void updateQuestion_failureIsMappedToApiError() {
        Result<Question> result = Result.failure(new Failure(FailureReason.NOT_FOUND, "Question not found"));
        when(questionService.updateQuestion(eq(7L), any(), any())).thenReturn(result);
        when(userRepo.findByEmail(any())).thenReturn(Optional.of(mock(User.class)));

        restTestClient.put()
                .uri("/api/questions/7")
                .body(new NewQuestionDto("", Set.of(), Set.of()))
                .exchange();

        verify(mapper).map(result, "/api/questions/7");
    }

    @Test
    @WithMockUser(username = "user@email.com")
    void deleteQuestion_returnsNoContent() {
        var user = new User("user@email.com", "u");
        when(userRepo.findByEmail("user@email.com")).thenReturn(Optional.of(user));
        when(questionService.deleteQuestion(7L, user)).thenReturn(Result.success(null));

        restTestClient.delete()
                .uri("/api/questions/7")
                .exchange()
                .expectStatus().isNoContent();
    }

    @Test
    @WithMockUser(username = "user@email.com")
    void deleteQuestion_failureIsMappedToApiError() {
        Result<Void> result = Result.failure(new Failure(FailureReason.NOT_FOUND, "Question not found"));
        when(questionService.deleteQuestion(eq(7L), any())).thenReturn(result);
        when(userRepo.findByEmail(any())).thenReturn(Optional.of(mock(User.class)));

        restTestClient.delete()
                .uri("/api/questions/7")
                .exchange();

        verify(mapper).map(result, "/api/questions/7");
    }

}
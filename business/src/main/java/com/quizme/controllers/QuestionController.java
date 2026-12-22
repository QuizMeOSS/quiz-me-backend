package com.quizme.controllers;

import com.quizme.dto.QuestionDto;
import com.quizme.dto.NewQuestionDto;
import com.quizme.dto.SearchQuestionsDto;
import com.quizme.mappers.ResultToResponseEntityMapper;
import com.quizme.repos.UserRepo;
import com.quizme.services.QuestionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/questions")
public class QuestionController {

    private final ResultToResponseEntityMapper responseMapper;
    private final QuestionService questionService;
    private final UserRepo userRepo;

    public QuestionController(
            ResultToResponseEntityMapper responseMapper,
            QuestionService questionService,
            UserRepo userRepo
    ) {
        this.responseMapper = responseMapper;
        this.questionService = questionService;
        this.userRepo = userRepo;
    }

    @GetMapping
    public ResponseEntity<?> searchQuestions(
            @ModelAttribute(binding = false) SearchQuestionsDto requestDto,
            @AuthenticationPrincipal UserDetails authUser,
            HttpServletRequest request
    ) {
        var user = userRepo.findByEmail(authUser.getUsername()).get();
        var result = questionService.searchQuestions(requestDto, user);

        if (result.failure() != null) {
            return responseMapper.map(result, request.getRequestURI());
        }

        return ResponseEntity.ok(result.success());
    }

    @PostMapping
    public ResponseEntity<?> newQuestion(
            @RequestBody NewQuestionDto requestDto,
            @AuthenticationPrincipal UserDetails authUser,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest request
    ) {
        var user = userRepo.findByEmail(authUser.getUsername())
                .get(); // since we were able to authenticate user, then they exist

        var result = questionService.createQuestion(requestDto, user, idempotencyKey);

        if (result.failure() != null) {
            return responseMapper.map(result, request.getRequestURI());
        }

        return ResponseEntity.ok(QuestionDto.fromEntity(result.success()));
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> updateQuestion(
            @PathVariable long id,
            @RequestBody NewQuestionDto requestDto,
            @AuthenticationPrincipal UserDetails authUser,
            HttpServletRequest request
    ) {
        var user = userRepo.findByEmail(authUser.getUsername()).get();
        var result = questionService.updateQuestion(id, requestDto, user);

        if (result.failure() != null) {
            return responseMapper.map(result, request.getRequestURI());
        }

        return ResponseEntity.ok(QuestionDto.fromEntity(result.success()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteQuestion(
            @PathVariable long id,
            @AuthenticationPrincipal UserDetails authUser,
            HttpServletRequest request
    ) {
        var user = userRepo.findByEmail(authUser.getUsername()).get();
        var result = questionService.deleteQuestion(id, user);

        if (result.failure() != null) {
            return responseMapper.map(result, request.getRequestURI());
        }

        return ResponseEntity.noContent().build();
    }
}

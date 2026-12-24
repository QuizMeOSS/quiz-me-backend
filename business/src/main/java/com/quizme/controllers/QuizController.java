package com.quizme.controllers;

import com.quizme.dto.NewQuizDto;
import com.quizme.dto.SubmittedQuizDto;
import com.quizme.mappers.ResultToResponseEntityMapper;
import com.quizme.repos.UserRepo;
import com.quizme.services.QuizService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/quiz")
public class QuizController {

    private final UserRepo userRepo;
    private final QuizService quizService;
    private final ResultToResponseEntityMapper responseMapper;

    public QuizController(
            UserRepo userRepo,
            QuizService quizService,
            ResultToResponseEntityMapper responseMapper
    ) {
        this.userRepo = userRepo;
        this.quizService = quizService;
        this.responseMapper = responseMapper;
    }

    @PostMapping("/new")
    public ResponseEntity<?> createQuiz(
            @Valid @RequestBody NewQuizDto requestDto,
            @AuthenticationPrincipal UserDetails authUser,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest request) {
        var user = userRepo.findByEmail(authUser.getUsername())
                .get(); // since we were able to authenticate user, then they exist

        var result = quizService.createQuiz(requestDto, user, idempotencyKey);
        if (result.failure() != null) {
            return responseMapper.map(result, request.getRequestURI());
        }
        return ResponseEntity.ok(result.success());
    }

    @PostMapping("/submit")
    public ResponseEntity<?> submitQuiz(@RequestBody SubmittedQuizDto requestDto,
                                        @AuthenticationPrincipal UserDetails authUser,
                                        HttpServletRequest request) {
        var user = userRepo.findByEmail(authUser.getUsername())
                .get(); // since we were able to authenticate user, then they exist

        var result = quizService.submitQuiz(requestDto, user);
        if (result.failure() != null) {
            return responseMapper.map(result, request.getRequestURI());
        }
        return ResponseEntity.ok(result.success());
    }
}

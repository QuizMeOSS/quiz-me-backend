package com.quizme.dto;

import com.quizme.services.questionspicker.QuestionsPicker;
import jakarta.validation.constraints.Min;

import java.util.Set;

public record NewQuizDto(
        @Min(value = 1, message = "Quiz must have at least one question")
        int questionsCount,
        QuestionsPicker.Strategy questionsPickingStrategy,
        Set<Long> categoryIds) {

    public NewQuizDto {
        if (questionsPickingStrategy == null) {
            questionsPickingStrategy = QuestionsPicker.Strategy.RANDOM;
        }
        // no categories means questions from all categories are applicable
        categoryIds = categoryIds == null ? Set.of() : Set.copyOf(categoryIds);
    }

    public NewQuizDto(int questionsCount, QuestionsPicker.Strategy questionsPickingStrategy) {
        this(questionsCount, questionsPickingStrategy, Set.of());
    }
}

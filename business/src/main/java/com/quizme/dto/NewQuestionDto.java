package com.quizme.dto;

import java.util.Set;

public record NewQuestionDto(
        String question,
        Set<QuestionChoiceDto> choices,
        Set<Long> categories,
        int aiGeneratedChoicesCount
) {
    public NewQuestionDto(String question, Set<QuestionChoiceDto> choices, Set<Long> categories) {
        this(question, choices, categories, 0);
    }
}

package com.quizme.dto;

import java.util.List;

public record QuizQuestionReportDto(
        long questionId,
        String question,
        boolean isCorrect,
        List<QuizChoiceReportDto> choices
) {
}

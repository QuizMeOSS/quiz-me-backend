package com.quizme.dto;

import java.util.List;

public record QuizReportDto(
        long quizId,
        int correctCount,
        int totalCount,
        double percentage,
        List<QuizQuestionReportDto> questions
) {
    public static QuizReportDto of(long quizId, List<QuizQuestionReportDto> questions) {
        int correctCount = (int) questions.stream().filter(QuizQuestionReportDto::isCorrect).count();
        double percentage = questions.isEmpty() ? 0 : correctCount * 100.0 / questions.size();
        return new QuizReportDto(quizId, correctCount, questions.size(), percentage, questions);
    }
}

package com.quizme.dto;

public record QuizChoiceReportDto(int id, String choice, boolean isCorrect, boolean selected) {
}

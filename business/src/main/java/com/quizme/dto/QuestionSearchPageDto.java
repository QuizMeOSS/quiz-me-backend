package com.quizme.dto;

import java.util.List;

public record QuestionSearchPageDto(
        List<QuestionDto> questions,
        String nextCursor
) {
}

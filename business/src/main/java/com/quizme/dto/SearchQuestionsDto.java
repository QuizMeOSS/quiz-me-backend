package com.quizme.dto;

import org.springframework.data.domain.Sort;

import java.util.Set;

public record SearchQuestionsDto(
        String q,
        Integer choiceCount,
        Set<Long> categoryIds,
        Sort.Direction direction,
        String cursor
) {
    public SearchQuestionsDto {
        q = q == null ? "" : q;
        categoryIds = categoryIds == null ? Set.of() : categoryIds;
        direction = direction == null ? Sort.Direction.DESC : direction;
    }
}

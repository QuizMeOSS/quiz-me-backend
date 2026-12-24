package com.quizme.services.questionspicker;

import com.quizme.entities.User;
import com.quizme.repos.QuestionRepo;
import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * @param categoryIds when not empty, only questions having at least one of these categories are applicable
 */
public record QuestionsPickerContext(
        @Nullable User user,
        @Nullable QuestionRepo questionRepo,
        Set<Long> categoryIds
) {
    public QuestionsPickerContext(@Nullable User user, @Nullable QuestionRepo questionRepo) {
        this(user, questionRepo, Set.of());
    }
}

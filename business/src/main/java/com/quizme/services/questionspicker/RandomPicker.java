package com.quizme.services.questionspicker;

import com.quizme.entities.Question;
import com.quizme.entities.User;
import com.quizme.repos.QuestionRepo;
import org.jspecify.annotations.NonNull;
import org.springframework.data.domain.Sort;

import java.util.HashSet;
import java.util.Set;

public class RandomPicker implements QuestionsPicker {

    private final QuestionRepo questionRepo;
    private final User user;
    private final Set<Long> categoryIds;

    public RandomPicker(
            @NonNull QuestionsPickerContext context
    ) {
        this.user = context.user();
        this.questionRepo = context.questionRepo();
        this.categoryIds = context.categoryIds();
        if(user == null || questionRepo == null){
            throw new IllegalArgumentException("question picker missing context");
        }
    }

    @Override
    public @NonNull Set<Question> pick(int numberOfQuestions) {
        // The database picks the random IDs, limited to the requested number.
        // Getting fewer IDs than requested means these are all the applicable questions.
        var pickedIds = questionRepo.findRandomIdsByUser(user, categoryIds, !categoryIds.isEmpty(), numberOfQuestions);
        if (pickedIds.size() < numberOfQuestions) {
            throw new InsufficientQuestionsException(numberOfQuestions, pickedIds.size());
        }
        return new HashSet<>(questionRepo.findAllWithChoicesByUserAndIdIn(user, pickedIds, Sort.unsorted()));
    }
}

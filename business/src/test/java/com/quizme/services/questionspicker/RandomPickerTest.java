package com.quizme.services.questionspicker;

import com.quizme.entities.Question;
import com.quizme.entities.User;
import com.quizme.repos.QuestionRepo;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class RandomPickerTest {

    QuestionRepo repo = mock(QuestionRepo.class);
    static User user = mock(User.class);
    RandomPicker picker = new RandomPicker(new QuestionsPickerContext(user, repo));

    // some dummy questions to be used in tests
    static Question q1 = new Question(user, "q1", Set.of());
    static Question q2 = new Question(user, "q2", Set.of());
    static Question q3 = new Question(user, "q3", Set.of());

    @Test
    void constructor_THROWS_IllegalArgumentEx_WHEN_contextMissing() {
        assertThrows(IllegalArgumentException.class, () -> new RandomPicker(new QuestionsPickerContext(null, repo)));
        assertThrows(IllegalArgumentException.class, () -> new RandomPicker(new QuestionsPickerContext(user, null)));
    }

    @Test
    void pick_THROWS_InsufficientQuestionsEx_WHEN_databaseReturnsFewerQuestionsThanRequested() {
        when(repo.findRandomIdsByUser(user, Set.of(), false, 2)).thenReturn(List.of(1L));

        // only 1 question available but 2 requested -> insufficient
        var ex = assertThrows(InsufficientQuestionsException.class, () -> picker.pick(2));

        assertEquals(2, ex.getRequestedCount());
        assertEquals(1, ex.getAvailableCount());
        verify(repo, never()).findAllWithChoicesByUserAndIdIn(any(), any(), any());
    }

    @Test
    void pick_ASKS_databaseForOnlyRequestedNumberOfQuestions_WHEN_noCategoriesSpecified() {
        when(repo.findRandomIdsByUser(user, Set.of(), false, 2)).thenReturn(List.of(1L, 3L));
        when(repo.findAllWithChoicesByUserAndIdIn(user, List.of(1L, 3L), Sort.unsorted())).thenReturn(List.of(q1, q3));

        assertEquals(Set.of(q1, q3), picker.pick(2));
    }

    @Test
    void pick_ASKS_databaseForQuestionsInSelectedCategories_WHEN_categoriesSpecified() {
        when(repo.findRandomIdsByUser(user, Set.of(1L, 2L), true, 2)).thenReturn(List.of(2L, 3L));
        when(repo.findAllWithChoicesByUserAndIdIn(user, List.of(2L, 3L), Sort.unsorted())).thenReturn(List.of(q2, q3));
        picker = new RandomPicker(new QuestionsPickerContext(user, repo, Set.of(1L, 2L)));

        assertEquals(Set.of(q2, q3), picker.pick(2));
    }

    @Test
    void pick_THROWS_InsufficientQuestionsEx_WHEN_notEnoughQuestionsInSelectedCategories() {
        when(repo.findRandomIdsByUser(user, Set.of(3L), true, 2)).thenReturn(List.of(1L));
        picker = new RandomPicker(new QuestionsPickerContext(user, repo, Set.of(3L)));

        var ex = assertThrows(InsufficientQuestionsException.class, () -> picker.pick(2));

        assertEquals(1, ex.getAvailableCount());
    }
}

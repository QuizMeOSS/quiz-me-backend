package com.quizme.repos;

import com.quizme.entities.QuestionChoice;
import com.quizme.entities.QuestionChoiceId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface QuestionChoiceRepo extends JpaRepository<QuestionChoice, QuestionChoiceId> {

    @Modifying(flushAutomatically = true)
    @Query("delete from QuestionChoice c where c.id.questionId = :questionId")
    void deleteAllByQuestionId(long questionId);
}
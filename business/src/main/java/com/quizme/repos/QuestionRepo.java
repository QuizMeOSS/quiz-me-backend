package com.quizme.repos;

import com.quizme.entities.Question;
import com.quizme.entities.User;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Repository
public interface QuestionRepo extends JpaRepository<Question, Long> {
    String SEARCH_POSITIONS = """
            select q.id as id, q.createdAt as createdAt from Question q
            where q.user = :user
              and (:query = '' or locate(lower(:query), lower(q.question)) > 0
                   or exists (select 1 from QuestionChoice c where c.id.questionId = q.id
                              and locate(lower(:query), lower(c.choice)) > 0))
              and (:choiceCount is null or size(q.choices) + q.aiGeneratedChoicesCount = :choiceCount)
              and (:filterCategories = false
                   or exists (select 1 from Question categorized join categorized.categories c
                              where categorized.id = q.id and c.id in :categoryIds))
            """;

    /**
     * Picks up to {@code maxRows} random question IDs of the user, in the database.
     * A question is included if it belongs to any of the given categories (when {@code filterCategories} is true).
     */
    @Query("""
            select q.id from Question q
            where q.user = :user
              and (:filterCategories = false
                   or exists (select 1 from Question categorized join categorized.categories c
                              where categorized.id = q.id and c.id in :categoryIds))
            order by random()
            limit :maxRows
            """)
    List<Long> findRandomIdsByUser(User user, Set<Long> categoryIds, boolean filterCategories, int maxRows);

    @EntityGraph(attributePaths = {"choices", "categories"})
    List<Question> findAllWithChoicesByUserAndIdIn(User user, Collection<Long> ids, Sort sort);

    Optional<Question> findByIdAndUser(long id, User user);

    // Quizzes keep their own copy of the choices, so the database cascades the removal from them.
    long deleteByIdAndUser(long id, User user);

    @Query(SEARCH_POSITIONS + """
              and (q.createdAt, q.id) > (:cursorDate, :cursorId)
            order by q.createdAt asc, q.id asc
            limit :maxRows
            """)
    List<SearchPosition> searchPositionsAscending(User user, String query, Integer choiceCount, Set<Long> categoryIds,
                                                  boolean filterCategories, LocalDateTime cursorDate, Long cursorId,
                                                  int maxRows);

    @Query(SEARCH_POSITIONS + """
              and (q.createdAt, q.id) < (:cursorDate, :cursorId)
            order by q.createdAt desc, q.id desc
            limit :maxRows
            """)
    List<SearchPosition> searchPositionsDescending(User user, String query, Integer choiceCount, Set<Long> categoryIds,
                                                   boolean filterCategories, LocalDateTime cursorDate, Long cursorId,
                                                   int maxRows);

    interface SearchPosition {
        Long getId();

        LocalDateTime getCreatedAt();
    }
}

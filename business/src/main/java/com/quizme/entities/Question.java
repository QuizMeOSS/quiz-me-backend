package com.quizme.entities;

import jakarta.persistence.*;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

@Entity
@Table(
        name = "questions",
        uniqueConstraints = {
                @UniqueConstraint(name = "user_question", columnNames = {"user_id", "question"})
        })
public class Question {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private long id;
    @Column(nullable = false)
    private String question;

    @ManyToOne
    @JoinColumn(name = "user_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private User user;
    @ManyToMany(fetch = FetchType.EAGER) // will probably always need categories
    @JoinTable(
            name = "questions_categories",
            joinColumns = @JoinColumn(name = "question_id"),
            inverseJoinColumns = @JoinColumn(name = "category_id")
    )
    private Set<Category> categories;

    @OneToMany
    @JoinColumn(name = "question_id", insertable = false, updatable = false)
    private Set<QuestionChoice> choices = new HashSet<>();

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "ai_generated_choices_count", nullable = false)
    private int aiGeneratedChoicesCount;

    protected Question() {
    }

    public Question(User user, String question, Set<Category> categories) {
        this(user, question, categories, 0);
    }

    public Question(User user, String question, Set<Category> categories, int aiGeneratedChoicesCount) {
        this.user = user;
        this.question = question;
        this.categories = categories;
        this.aiGeneratedChoicesCount = aiGeneratedChoicesCount;
    }

    public long getId() {
        return id;
    }

    public String getQuestion() {
        return question;
    }

    public Set<Category> getCategories() {
        return categories;
    }

    public Set<QuestionChoice> getChoices() {
        return choices;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public int getAiGeneratedChoicesCount() {
        return aiGeneratedChoicesCount;
    }

    public void setChoices(Set<QuestionChoice> choices) {
        this.choices = choices;
    }

    public void setQuestion(String question) {
        this.question = question;
    }

    public void setCategories(Set<Category> categories) {
        this.categories = categories;
    }

    public void setAiGeneratedChoicesCount(int aiGeneratedChoicesCount) {
        this.aiGeneratedChoicesCount = aiGeneratedChoicesCount;
    }
}

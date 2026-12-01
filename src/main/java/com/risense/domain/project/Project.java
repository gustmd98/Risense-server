package com.risense.domain.project;

import com.risense.domain.user.User;
import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.time.LocalDate;
import java.time.LocalTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "projects")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Project {

    public static Project create(User creator, OffsetDateTime now) {
        Project project = new Project();
        project.createdBy = creator;
        project.status = ProjectStatus.IN_PROGRESS;
        project.createdAt = now;
        project.updatedAt = now;
        return project;
    }

    public void close(OffsetDateTime now) {
        status = ProjectStatus.CLOSED;
        closedAt = now;
        updatedAt = now;
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "title", nullable = false, length = 100)
    private String title;

    @Column(name = "project_type", nullable = false, length = 20)
    private String projectType = "other";

    @Column(name = "class_name", nullable = true, length = 100)
    private String className;

    @Column(name = "deadline", nullable = false)
    private LocalDate deadline;

    @Column(name = "checkin_time", nullable = false, columnDefinition = "time(6)")
    private LocalTime checkinTime;

    @Column(name = "checkin_frequency", nullable = false)
    private Integer checkinFrequency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ProjectStatus status;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false, foreignKey = @ForeignKey(name = "fk_projects_user"))
    private User createdBy;

    @Column(name = "deleted_at")
    private OffsetDateTime deletedAt;

    @Column(name = "closed_at", nullable = true)
    private OffsetDateTime closedAt;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;
}

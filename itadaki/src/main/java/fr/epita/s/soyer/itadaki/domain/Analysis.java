package fr.epita.s.soyer.itadaki.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name="analyses", uniqueConstraints=@UniqueConstraint(columnNames={"meal_id","revision"}))
public class Analysis {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY, optional=false) @JoinColumn(name="meal_id") private Meal meal;
    @Column(nullable=false) private int revision;
    @Column(nullable=false) private Instant createdAt;
    @Column(nullable=false, length=20) private String source;
    @Column(length=2000) private String feedback;
    @Lob @Column(nullable=false) private String estimateJson;
    protected Analysis() {}
    public Analysis(Meal meal, int revision, String source, String feedback, String estimateJson) {
        this.meal=meal; this.revision=revision; this.source=source; this.feedback=feedback;
        this.estimateJson=estimateJson; this.createdAt=Instant.now();
    }
    public Long getId() { return id; }
    public int getRevision() { return revision; }
    public Instant getCreatedAt() { return createdAt; }
    public String getSource() { return source; }
    public String getFeedback() { return feedback; }
    public String getEstimateJson() { return estimateJson; }
}

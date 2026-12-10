package fr.epita.s.soyer.itadaki.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name="meals", indexes=@Index(name="idx_meal_eaten_at", columnList="eatenAt"))
public class Meal {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @Column(nullable=false) private Instant createdAt;
    @Column(nullable=false) private Instant eatenAt;
    @Lob @Column(nullable=false) private byte[] photo;
    @Column(nullable=false, length=30) private String mimeType;
    @OneToMany(mappedBy="meal", cascade=CascadeType.ALL, orphanRemoval=true)
    @OrderBy("revision ASC") private List<Analysis> analyses = new ArrayList<>();
    protected Meal() {}
    public Meal(byte[] photo, String mimeType, Instant eatenAt) {
        this.photo=photo; this.mimeType=mimeType; this.eatenAt=eatenAt; this.createdAt=Instant.now();
    }
    public void addAnalysis(Analysis analysis) { analyses.add(analysis); }
    public Long getId() { return id; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getEatenAt() { return eatenAt; }
    public byte[] getPhoto() { return photo; }
    public String getMimeType() { return mimeType; }
    public List<Analysis> getAnalyses() { return analyses; }
}

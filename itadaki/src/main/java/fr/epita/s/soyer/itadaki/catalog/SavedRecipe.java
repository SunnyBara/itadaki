package fr.epita.s.soyer.itadaki.catalog;

import jakarta.persistence.*;
import java.time.Instant;
import fr.epita.s.soyer.itadaki.recipes.RecipeModels.Provenance;
import fr.epita.s.soyer.itadaki.recipes.IngredientNames;

@Entity @Table(name="nutrition_recipes",indexes=@Index(name="idx_recipe_family",columnList="dishFamily"))
public class SavedRecipe {
    @Id private String id;
    @Column(length=160,nullable=false) private String name;
    @Lob @Column(nullable=false) private String snapshotJson;
    @Column(length=64,unique=true) private String fingerprint;
    private Instant createdAt,lastUsedAt;
    private String dishFamily;
    private long useCount;
    @Column(length=24) private String sourceType;
    @Column(length=120) private String sourcePublisher;
    @Column(length=2000) private String sourceUrl,originalUrl,sourceRecipeId;
    @Column(length=200) private String sourceAuthor;
    private Instant sourceConsultedAt;
    @Version private Long version;
    protected SavedRecipe() {}
    public SavedRecipe(String id,String name,String snapshotJson,String fingerprint,Provenance source) {
        this.id=id;this.name=name;this.snapshotJson=snapshotJson;this.fingerprint=fingerprint;createdAt=Instant.now();dishFamily=IngredientNames.family(name);
        if(source!=null) {sourceType=source.type();sourcePublisher=source.publisher();sourceUrl=source.sourceUrl();originalUrl=source.originalUrl();
            sourceRecipeId=source.sourceRecipeId();sourceAuthor=source.author();sourceConsultedAt=source.consultedAt();}
    }
    public void markUsed() {useCount++;lastUsedAt=Instant.now();}
    public String getId(){return id;} public String getName(){return name;} public String getSnapshotJson(){return snapshotJson;}
    public long getUseCount(){return useCount;} public Instant getLastUsedAt(){return lastUsedAt;}
    public String getSourcePublisher(){return sourcePublisher;} public String getSourceType(){return sourceType;}
    public String getSourceUrl(){return sourceUrl;} public String getFingerprint(){return fingerprint;}
}

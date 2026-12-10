package fr.epita.s.soyer.itadaki.ai;

import fr.epita.s.soyer.itadaki.api.Estimate;

public interface MealAnalyzer {
    Estimate analyze(byte[] photo, String mimeType, String previousAnalyses, String feedback);
    String source();
}

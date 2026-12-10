package fr.epita.s.soyer.itadaki.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;

@Configuration
public class AppConfiguration {
    @Bean ZoneId applicationTimeZone(@Value("${itadaki.time-zone}") String zone) { return ZoneId.of(zone); }
    @Bean RestClientCustomizer aiTimeouts() {
        return builder -> {
            var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
            var factory=new JdkClientHttpRequestFactory(client);
            factory.setReadTimeout(Duration.ofSeconds(180));
            builder.requestFactory(factory);
        };
    }
    @Bean OpenAPI openAPI() {
        return new OpenAPI().info(new Info().title("Itadaki API").version("1.0")
            .description("Journal alimentaire local : photos, estimations, corrections et statistiques. "
                +"Références Ciqual pour 100 g, recettes calculées à partir des ingrédients et portions explicitement déclarées."));
    }
}

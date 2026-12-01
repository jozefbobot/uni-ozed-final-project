package sk.studybuddy;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.net.http.HttpClient;
import java.time.Duration;

@SpringBootApplication
@EnableConfigurationProperties(StudyBuddyApplication.Settings.class)
public class StudyBuddyApplication {
    public static void main(String[] args) {
        SpringApplication.run(StudyBuddyApplication.class, args);
    }

    @Bean
    ThreadPoolTaskExecutor studyJobs() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(24);
        executor.setThreadNamePrefix("studybuddy-");
        executor.setAwaitTerminationSeconds(5);
        return executor;
    }

    @Bean
    RestClientCustomizer modelTimeouts() {
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(12)).build();
        return builder -> {
            var requests = new JdkClientHttpRequestFactory(client);
            requests.setReadTimeout(Duration.ofMinutes(3));
            builder.requestFactory(requests);
        };
    }

    @ConfigurationProperties("studybuddy")
    record Settings(
            String dataDir, String databaseUrl, String databaseUser, String databasePassword,
            String aiProvider, String openaiApiKey, String openaiBaseUrl, String openaiModel,
            String ollamaBaseUrl, String ollamaModel, int ollamaContextWindow, boolean demoEnabled) {}
}

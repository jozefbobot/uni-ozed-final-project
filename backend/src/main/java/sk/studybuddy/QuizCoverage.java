package sk.studybuddy;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static sk.studybuddy.Domain.*;

final class QuizCoverage {
    private static final Pattern WORD = Pattern.compile("\\S+", Pattern.UNICODE_CHARACTER_CLASS);

    private QuizCoverage() {}

    static boolean usesPages(Material material, List<Source> sources) {
        return material.type() == MaterialType.PDF
                && (material.useImages() || sources.stream().allMatch(source -> source.text().isBlank()));
    }

    static Coverage forMaterial(Material material) {
        StudyContent content = material.content();
        if (content == null) return null;
        var coverage = measure(content.sources(), citedSources(content.topics()), material.coverageTarget(),
                usesPages(material, content.sources()));
        return coverage.total() == 0 ? null : coverage;
    }

    static Set<String> citedSources(Collection<Topic> topics) {
        return topics.stream().flatMap(topic -> topic.subtopics().stream())
                .flatMap(subtopic -> subtopic.questions().stream())
                .flatMap(question -> question.sourceIds().stream())
                .collect(Collectors.toSet());
    }

    static Coverage measure(List<Source> sources, Set<String> cited, int target, boolean pageBased) {
        int total = 0;
        int covered = 0;
        for (Source source : sources) {
            int amount = pageBased ? 1 : (int) WORD.matcher(source.text()).results().count();
            total += amount;
            if (cited.contains(source.id())) covered += amount;
        }
        return new Coverage(covered, total, target, pageBased);
    }
}

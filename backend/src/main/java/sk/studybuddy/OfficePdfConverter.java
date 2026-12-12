package sk.studybuddy;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static sk.studybuddy.Domain.MaterialType;

@Component
class OfficePdfConverter {
    private static final String WORD_SCRIPT = """
            on run argv
                set sourceFile to (POSIX file (item 1 of argv)) as alias
                set targetName to (POSIX file (item 2 of argv)) as text
                tell application "/Applications/Microsoft Word.app"
                    with timeout of 45 seconds
                        set convertedDocument to open sourceFile read only true add to recent files false
                        try
                            save as convertedDocument file name targetName file format format PDF add to recent files false
                        on error reason number code
                            close convertedDocument saving no
                            error reason number code
                        end try
                        close convertedDocument saving no
                    end timeout
                end tell
            end run
            """;

    private static final String POWERPOINT_SCRIPT = """
            on run argv
                set sourceFile to (POSIX file (item 1 of argv)) as alias
                set targetFile to POSIX file (item 2 of argv)
                set sourceName to item 3 of argv
                tell application "/Applications/Microsoft PowerPoint.app"
                    with timeout of 45 seconds
                        open sourceFile
                        set convertedPresentation to presentation sourceName
                        try
                            set print hidden slides of print options of convertedPresentation to true
                            save convertedPresentation in targetFile as save as PDF
                        on error reason number code
                            close convertedPresentation saving no
                            error reason number code
                        end try
                        close convertedPresentation saving no
                    end timeout
                end tell
            end run
            """;

    Path convert(Path original, MaterialType type, Path workingDirectory) throws IOException {
        String baseName = workingDirectory.getFileName().toString();
        Path input = Files.copy(original, workingDirectory.resolve(baseName + "." + type.extension));
        Path output = workingDirectory.resolve(baseName + ".pdf");

        var application = type == MaterialType.WORD ? "/Applications/Microsoft Word.app" : "/Applications/Microsoft PowerPoint.app";
        if (Files.isDirectory(Path.of(application))) {
            String script = type == MaterialType.WORD ? WORD_SCRIPT : POWERPOINT_SCRIPT;
            run(List.of("/usr/bin/osascript", "-e", script, input.toString(), output.toString(),
                    input.getFileName().toString()), workingDirectory);
            if (Files.isRegularFile(output)) return output;
        }

        var command = new ArrayList<String>();
        Path macLibreOffice = Path.of("/Applications/LibreOffice.app/Contents/MacOS/soffice");
        command.add(Files.isExecutable(macLibreOffice) ? macLibreOffice.toString() : "soffice");
        command.addAll(List.of("-env:UserInstallation=" + workingDirectory.resolve("office-profile").toUri(),
                "--headless", "--norestore", "--convert-to",
                type == MaterialType.WORD ? "pdf:writer_pdf_Export"
                        : "pdf:impress_pdf_Export:{\"ExportHiddenSlides\":{\"type\":\"boolean\",\"value\":\"true\"}}",
                "--outdir", workingDirectory.toString(), input.toString()));
        run(command, workingDirectory);
        if (!Files.isRegularFile(output)) {
            throw new IOException("Office conversion did not produce a PDF");
        }
        return output;
    }

    private void run(List<String> command, Path directory) throws IOException {
        var builder = new ProcessBuilder(command).directory(directory.toFile())
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
        builder.environment().remove("OPENAI_API_KEY");
        builder.environment().remove("STUDYBUDDY_DATABASE_PASSWORD");
        Process process;
        try {
            process = builder.start();
        } catch (IOException unavailable) {
            return;
        }
        try {
            if (!process.waitFor(50, TimeUnit.SECONDS)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        } catch (InterruptedException interrupted) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("Office conversion was interrupted", interrupted);
        }
    }
}

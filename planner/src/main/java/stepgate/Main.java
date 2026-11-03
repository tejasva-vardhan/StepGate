package stepgate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Main {
    public static void main(String[] args) {
        System.exit(run(args));
    }

    static int run(String[] args) {
        if (args.length != 1) {
            System.err.println("usage: planner <workflow.json>");
            return 2;
        }
        String text;
        try {
            text = Files.readString(Path.of(args[0]));
        } catch (IOException e) {
            System.err.println("rejected: invalid workflow: cannot read file");
            return 2;
        }
        Workflow workflow;
        try {
            workflow = Workflow.parse(text);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            return 2;
        }

        String base = System.getenv("STEPGATE_URL");
        if (base == null || base.isBlank()) {
            base = "http://127.0.0.1:8080";
        }
        try {
            Planner.Outcome outcome = new Planner(new HttpRunnerClient(base)).run(workflow);
            if (outcome.rejected()) {
                System.err.println("rejected: cycle: " + String.join(", ", outcome.stuck));
                return 2;
            }
            String json = outcome.report.json();
            Files.writeString(Path.of("report.json"), json);
            System.out.print(json);
            return outcome.report.exitCode();
        } catch (IOException e) {
            String message = e.getMessage();
            System.err.println(message == null || message.isBlank() ? "runner unreachable" : message);
            return 1;
        }
    }
}

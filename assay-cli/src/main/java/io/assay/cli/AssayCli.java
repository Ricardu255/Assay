package io.assay.cli;

import io.assay.adapters.AdapterLoader;
import io.assay.bootstrap.Stores;
import io.assay.engine.CaseLoader;
import io.assay.engine.CircuitBreaker;
import io.assay.engine.EvaluationEngine;
import io.assay.engine.EvaluationListener;
import io.assay.engine.EvaluationSettings;
import io.assay.engine.LlmReviewer;
import io.assay.json.Json;
import io.assay.llm.OpenAiCompatibleReviewer;
import io.assay.metrics.LlmJudge;
import io.assay.metrics.Metric;
import io.assay.metrics.MetricCache;
import io.assay.metrics.MetricConfig;
import io.assay.metrics.MetricPresets;
import io.assay.model.EvalCase;
import io.assay.model.EvaluationBudget;
import io.assay.model.ProjectAdapter;
import io.assay.model.TestSelection;
import io.assay.model.Values;
import io.assay.report.ConsoleReport;
import io.assay.report.Reporting;
import io.assay.runner.RetryPolicy;
import io.assay.selection.TestSelectionService;
import io.assay.store.Results;
import io.assay.store.file.FileMetricCache;
import io.assay.support.AtomicFiles;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The {@code assay} command line.
 *
 * <p>Exit codes are part of the contract other tools depend on: {@code 0} success, {@code 1} a hard
 * gate failed or a decision was negative, {@code 2} a usage error or a result that requires human
 * review. The last of these is deliberate — a run that needs a person should not look like a pass.
 */
public final class AssayCli {

    private static final String PROGRAM = "assay";

    @FunctionalInterface
    private interface Handler {
        int handle(CommandLine.Namespace args);
    }

    private record Command(CommandLine.Spec spec, Handler handler) {
        String name() {
            return spec.name();
        }
    }

    /** Every subcommand in help order; the single source for parsing, dispatch, and usage text. */
    private static final List<Command> COMMANDS = List.of(
            new Command(
                    new CommandLine.Spec("demo", "run the bundled example and open the dashboard")
                            .option("output", CommandLine.Kind.STRING, ".assay/runs")
                            .option("store", CommandLine.Kind.STRING, ".assay/store")
                            .option("port", CommandLine.Kind.INTEGER, "8080")
                            .flag("no-open")
                            .flag("no-serve"),
                    DemoCommand::run),
            new Command(
                    queueOptions(new CommandLine.Spec("serve", "view report artifacts in a local read-only dashboard")
                                    .option("output", CommandLine.Kind.STRING, ".assay/runs")
                                    .option("port", CommandLine.Kind.INTEGER, "8080"))
                            .flag("worker")
                            .flag("open-browser"),
                    QueueServeCommand::serve),
            new Command(
                    new CommandLine.Spec("quickstart", "create and run a first HTTP evaluation")
                            .option("endpoint", CommandLine.Kind.STRING, null)
                            .option("output-path", CommandLine.Kind.STRING, "output")
                            .option("keyword", CommandLine.Kind.STRING, "hello")
                            .option("events-path", CommandLine.Kind.STRING, null)
                            .option("request", CommandLine.Kind.STRING, "{\"message\":\"hello agent\"}")
                            .option("dir", CommandLine.Kind.STRING, ".assay/quickstart")
                            .option("workers", CommandLine.Kind.INTEGER, "1")
                            .option("timeout", CommandLine.Kind.DECIMAL, "30")
                            .flag("generate-only")
                            .flag("no-serve"),
                    QuickstartCommand::run),
            new Command(
                    runtime(new CommandLine.Spec("submit", "queue an evaluation run"))
                            .required("adapter", CommandLine.Kind.STRING)
                            .option("adapter-class", CommandLine.Kind.STRING, null)
                            .required("suite", CommandLine.Kind.STRING)
                            .required("cases", CommandLine.Kind.STRING)
                            .option("run-id", CommandLine.Kind.STRING, null)
                            .option("idempotency-key", CommandLine.Kind.STRING, null)
                            .option("max-attempts", CommandLine.Kind.INTEGER, "3"),
                    QueueSubmitCommand::submit),
            new Command(
                    queueOptions(new CommandLine.Spec("worker", "execute queued evaluation jobs"))
                            .flag("once"),
                    QueueWorkerCommand::worker),
            new Command(
                    new CommandLine.Spec("jobs", "list queued evaluation jobs")
                            .option("store", CommandLine.Kind.STRING, ".assay/store")
                            .option("limit", CommandLine.Kind.INTEGER, "20"),
                    QueueAdminCommands::jobs),
            new Command(
                    new CommandLine.Spec("cancel", "cancel a queued or running job")
                            .option("store", CommandLine.Kind.STRING, ".assay/store")
                            .required("job-id", CommandLine.Kind.STRING),
                    QueueAdminCommands::cancelJob),
            new Command(
                    new CommandLine.Spec("replay", "replay a failed evaluation job")
                            .option("store", CommandLine.Kind.STRING, ".assay/store")
                            .required("job-id", CommandLine.Kind.STRING)
                            .option("max-attempts", CommandLine.Kind.INTEGER, "3")
                            .option("max-replays", CommandLine.Kind.INTEGER, "3"),
                    QueueAdminCommands::replayJob),
            new Command(
                    new CommandLine.Spec("prune", "delete old runs and terminal job records")
                            .option("store", CommandLine.Kind.STRING, ".assay/store")
                            .option("output", CommandLine.Kind.STRING, ".assay/runs")
                            .option("keep-days", CommandLine.Kind.INTEGER, "30")
                            .option("keep-runs", CommandLine.Kind.INTEGER, "100")
                            .option("keep-jobs", CommandLine.Kind.INTEGER, "500")
                            .flag("dry-run"),
                    QueueAdminCommands::prune),
            new Command(
                    new CommandLine.Spec("reindex-jobs", "rebuild the file job run_id index")
                            .option("store", CommandLine.Kind.STRING, ".assay/store"),
                    QueueAdminCommands::reindexJobs),
            new Command(
                    runtime(new CommandLine.Spec("run", "run one externally supplied suite"))
                            .option("display", CommandLine.Kind.STRING, "none", "none", "failing", "passing", "all")
                            .option("max-display-cases", CommandLine.Kind.INTEGER, "20")
                            .required("adapter", CommandLine.Kind.STRING)
                            .option("adapter-class", CommandLine.Kind.STRING, null)
                            .required("suite", CommandLine.Kind.STRING)
                            .required("cases", CommandLine.Kind.STRING)
                            .option("run-id", CommandLine.Kind.STRING, null)
                            .flag("resume"),
                    AssayCli::runSuite),
            new Command(
                    new CommandLine.Spec("synth", "generate synthetic cases from documents or traces")
                            .option("from", CommandLine.Kind.STRING, "docs", "docs", "traces")
                            .required("input", CommandLine.Kind.STRING)
                            .required("out", CommandLine.Kind.STRING)
                            .option("scenario", CommandLine.Kind.STRING, "synthetic")
                            .option("expected-key", CommandLine.Kind.STRING, "answer")
                            .option("contexts-per-document", CommandLine.Kind.INTEGER, "2")
                            .option("per-context", CommandLine.Kind.INTEGER, "2")
                            .option("evolutions", CommandLine.Kind.INTEGER, "1")
                            .option("seed", CommandLine.Kind.INTEGER, "7")
                            .option("max-cases", CommandLine.Kind.INTEGER, "50")
                            .option("max-calls", CommandLine.Kind.INTEGER, "200")
                            .option("max-tokens", CommandLine.Kind.INTEGER, "400000")
                            .option("quality-threshold", CommandLine.Kind.DECIMAL, "7")
                            .option("max-rewrite-retries", CommandLine.Kind.INTEGER, "2")
                            .option("duplicate-threshold", CommandLine.Kind.DECIMAL, "0.9")
                            .option("chunk-chars", CommandLine.Kind.INTEGER, "1200")
                            .option("chunk-overlap", CommandLine.Kind.INTEGER, "150")
                            .option("base-url", CommandLine.Kind.STRING, null)
                            .option("model", CommandLine.Kind.STRING, null),
                    SynthCommand::run),
            new Command(
                    new CommandLine.Spec("attack", "generate adversarial cases from existing cases")
                            .required("input", CommandLine.Kind.STRING)
                            .required("out", CommandLine.Kind.STRING)
                            .option("categories", CommandLine.Kind.STRING, null)
                            .option("scenario", CommandLine.Kind.STRING, "adversarial")
                            .option("variants", CommandLine.Kind.INTEGER, "1")
                            .option("max-cases", CommandLine.Kind.INTEGER, "100")
                            .option("max-calls", CommandLine.Kind.INTEGER, "300")
                            .option("max-tokens", CommandLine.Kind.INTEGER, "600000")
                            .option("duplicate-threshold", CommandLine.Kind.DECIMAL, "0.9")
                            .option("base-url", CommandLine.Kind.STRING, null)
                            .option("model", CommandLine.Kind.STRING, null),
                    AttackCommand::run),
            new Command(
                    new CommandLine.Spec("calibrate", "compare human review decisions with the automatic verdict")
                            .option("store", CommandLine.Kind.STRING, ".assay/store")
                            .option("output", CommandLine.Kind.STRING, ".assay/calibration.md")
                            .option("metric", CommandLine.Kind.STRING, null),
                    CalibrationCommand::run),
            new Command(
                    new CommandLine.Spec("select-tests", "recommend test suites from the current Git diff")
                            .option("repository", CommandLine.Kind.STRING, ".")
                            .option("base", CommandLine.Kind.STRING, "HEAD")
                            .option("ai-provider", CommandLine.Kind.STRING, "none", "none", "local", "remote")
                            .option("ai-input", CommandLine.Kind.STRING, "auto", "auto", "raw", "summary")
                            .option("confidence-threshold", CommandLine.Kind.DECIMAL, "0.7")
                            .option("output", CommandLine.Kind.STRING, null),
                    AssayCli::selectTests),
            new Command(
                    new CommandLine.Spec("audit-scope", "audit a committed AI code change against a task")
                            .required("repository", CommandLine.Kind.STRING)
                            .required("base", CommandLine.Kind.STRING)
                            .required("target", CommandLine.Kind.STRING)
                            .required("spec", CommandLine.Kind.STRING)
                            .option("ai-provider", CommandLine.Kind.STRING, "none", "none", "local")
                            .option("adapter", CommandLine.Kind.STRING, null)
                            .option("adapter-class", CommandLine.Kind.STRING, null)
                            .option("regression", CommandLine.Kind.STRING, null)
                            .option("smoke", CommandLine.Kind.STRING, null)
                            .option("full", CommandLine.Kind.STRING, null)
                            .option("store", CommandLine.Kind.STRING, null)
                            .option("output", CommandLine.Kind.STRING, null)
                            .option("workers", CommandLine.Kind.INTEGER, "1")
                            .option("retries", CommandLine.Kind.INTEGER, "0")
                            .option("timeout", CommandLine.Kind.DECIMAL, "30"),
                    AuditScopeCommand::run),
            new Command(
                    runtime(new CommandLine.Spec(
                                    "release",
                                    "run targeted regression, smoke, then optional full"))
                            .required("adapter", CommandLine.Kind.STRING)
                            .option("adapter-class", CommandLine.Kind.STRING, null)
                            .required("regression", CommandLine.Kind.STRING)
                            .required("smoke", CommandLine.Kind.STRING)
                            .option("full", CommandLine.Kind.STRING, null)
                            .option("release-id", CommandLine.Kind.STRING, null),
                    EvolutionCommands::release),
            new Command(
                    new CommandLine.Spec("compare", "compare two stored runs with a flat release gate")
                            .required("baseline", CommandLine.Kind.STRING)
                            .required("candidate", CommandLine.Kind.STRING)
                            .option("store", CommandLine.Kind.STRING, ".assay/store")
                            .option("config", CommandLine.Kind.STRING, null)
                            .option("profile", CommandLine.Kind.STRING, "balanced", "none", "balanced", "strict")
                            .option("format", CommandLine.Kind.STRING, "markdown", "markdown", "json")
                            .option("output", CommandLine.Kind.STRING, null),
                    CompareCommand::compare),
            new Command(
                    runtime(new CommandLine.Spec(
                                    "evolve",
                                    "compare a baseline and candidate across improvement, regression, and holdout"))
                            .required("baseline-adapter", CommandLine.Kind.STRING)
                            .option("baseline-adapter-class", CommandLine.Kind.STRING, null)
                            .required("candidate-adapter", CommandLine.Kind.STRING)
                            .option("candidate-adapter-class", CommandLine.Kind.STRING, null)
                            .required("candidate", CommandLine.Kind.STRING)
                            .option("policy", CommandLine.Kind.STRING, null)
                            .required("improvement", CommandLine.Kind.STRING)
                            .required("regression", CommandLine.Kind.STRING)
                            .required("holdout", CommandLine.Kind.STRING)
                            .option("experiment-id", CommandLine.Kind.STRING, null),
                    EvolutionCommands::evolve),
            new Command(
                    evolutionRuntime(new CommandLine.Spec(
                                    "evolve-auto",
                                    "diagnose, generate, apply, and evaluate text candidates in a sandbox"))
                            .required("auto-adapter", CommandLine.Kind.STRING)
                            .option("adapter-class", CommandLine.Kind.STRING, null)
                            .option("policy", CommandLine.Kind.STRING, null)
                            .required("improvement", CommandLine.Kind.STRING)
                            .required("regression", CommandLine.Kind.STRING)
                            .required("holdout", CommandLine.Kind.STRING)
                            .option("loop-id", CommandLine.Kind.STRING, null)
                            .option("workspace", CommandLine.Kind.STRING, ".assay/workspaces")
                            .option("max-rounds", CommandLine.Kind.INTEGER, "3")
                            .option("max-candidates-per-round", CommandLine.Kind.INTEGER, "3")
                            .option("max-elapsed-seconds", CommandLine.Kind.DECIMAL, null)
                            .option("max-evolver-calls", CommandLine.Kind.INTEGER, null)
                            .flag("resume"),
                    EvolutionCommands::autoEvolve),
            new Command(
                    new CommandLine.Spec("review", "store the human final conclusion")
                            .option("store", CommandLine.Kind.STRING, ".assay/store")
                            .required("run-id", CommandLine.Kind.STRING)
                            .required("case-id", CommandLine.Kind.STRING)
                            .required(
                                    "decision",
                                    CommandLine.Kind.STRING,
                                    "confirmed_badcase",
                                    "false_positive",
                                    "accepted",
                                    "needs_follow_up")
                            .required("conclusion", CommandLine.Kind.STRING),
                    ReviewCommands::review),
            new Command(
                    new CommandLine.Spec("export", "export human-confirmed regression or few-shot candidates")
                            .option("store", CommandLine.Kind.STRING, ".assay/store")
                            .required("kind", CommandLine.Kind.STRING, "regression", "few-shot")
                            .required("output", CommandLine.Kind.STRING),
                    ReviewCommands::export),
            new Command(
                    new CommandLine.Spec("promote-review", "adjudicate one evaluator-Skill review sample")
                            .required("input", CommandLine.Kind.STRING)
                            .required("output", CommandLine.Kind.STRING)
                            .required(
                                    "outcome",
                                    CommandLine.Kind.STRING,
                                    "CORRECT",
                                    "PARTIALLY_CORRECT",
                                    "INCORRECT",
                                    "UNRESOLVED")
                            .required(
                                    "role",
                                    CommandLine.Kind.STRING,
                                    "improvement",
                                    "regression",
                                    "holdout",
                                    "pending")
                            .required("conclusion", CommandLine.Kind.STRING)
                            .required("reviewer", CommandLine.Kind.STRING)
                            .option("reviewed-at", CommandLine.Kind.STRING, null),
                    ReviewCommands::promoteReview));

    private AssayCli() {
    }

    public static void main(String[] argv) {
        System.exit(run(argv));
    }

    /** Runs the CLI and returns the process exit code; exposed for tests. */
    public static int run(String[] argv) {
        if (argv.length == 0) {
            System.err.print(usage());
            return 2;
        }
        String command = argv[0];
        if ("-h".equals(command) || "--help".equals(command)) {
            System.out.print(usage());
            return 0;
        }
        String[] rest = Arrays.copyOfRange(argv, 1, argv.length);
        try {
            Command selected = select(command);
            if (selected == null) {
                System.err.print(usage());
                System.err.println(PROGRAM + ": error: unknown command: " + command);
                return 2;
            }
            CommandLine.Namespace args = CommandLine.parse(selected.spec(), rest);
            return selected.handler().handle(args);
        } catch (CommandLine.UsageException error) {
            if (error.showUsage()) {
                System.err.print(usage());
            }
            System.err.println(PROGRAM + ": error: " + error.getMessage());
            return error.exitCode();
        } catch (RuntimeException error) {
            System.err.println(PROGRAM + ": error: " + error);
            return 1;
        }
    }

    private static final List<String> PRIMARY_COMMANDS =
            List.of("demo", "quickstart", "run", "compare", "serve", "review");

    private static final List<String> EXPERIMENTAL_COMMANDS =
            List.of("synth", "attack", "select-tests", "audit-scope", "evolve-auto");

    private static List<CommandLine.Spec> specs() {
        return COMMANDS.stream().map(Command::spec).toList();
    }

    /**
     * The default help keeps the first-run workflow visible; operational commands are advanced and
     * optional feature experiments are marked as experimental.
     */
    private static String usage() {
        List<CommandLine.Spec> primary = new ArrayList<>();
        List<CommandLine.Spec> advanced = new ArrayList<>();
        List<CommandLine.Spec> experimental = new ArrayList<>();
        for (CommandLine.Spec spec : specs()) {
            if (PRIMARY_COMMANDS.contains(spec.name())) {
                primary.add(spec);
            } else if (EXPERIMENTAL_COMMANDS.contains(spec.name())) {
                experimental.add(spec);
            } else {
                advanced.add(spec);
            }
        }
        primary.sort(Comparator.comparingInt(spec -> PRIMARY_COMMANDS.indexOf(spec.name())));
        experimental.sort(Comparator.comparingInt(spec -> EXPERIMENTAL_COMMANDS.indexOf(spec.name())));
        return CommandLine.usage(PROGRAM, primary, advanced, experimental);
    }

    private static Command select(String name) {
        return COMMANDS.stream().filter(candidate -> candidate.name().equals(name)).findFirst().orElse(null);
    }


    private static CommandLine.Spec queueOptions(CommandLine.Spec spec) {
        return spec.option("store", CommandLine.Kind.STRING, ".assay/store")
                .option("worker-id", CommandLine.Kind.STRING, null)
                .option("lease-seconds", CommandLine.Kind.INTEGER, "30")
                .option("poll", CommandLine.Kind.DECIMAL, "2")
                .option("retry-base-seconds", CommandLine.Kind.DECIMAL, "1")
                .option("retry-max-seconds", CommandLine.Kind.DECIMAL, "16")
                .option("retry-jitter", CommandLine.Kind.DECIMAL, "0.2");
    }

    private static CommandLine.Spec runtime(CommandLine.Spec spec) {
        return spec.option("store", CommandLine.Kind.STRING, ".assay/store")
                .option("output", CommandLine.Kind.STRING, ".assay/runs")
                .option("source", CommandLine.Kind.STRING, "online", "online", "offline")
                .option("workers", CommandLine.Kind.INTEGER, "1")
                .option("retries", CommandLine.Kind.INTEGER, "0")
                .option("timeout", CommandLine.Kind.DECIMAL, "30")
                .option("max-total-tokens", CommandLine.Kind.INTEGER, null)
                .option("max-cost-usd", CommandLine.Kind.DECIMAL, null)
                .option("reserve-output-tokens", CommandLine.Kind.INTEGER, "512")
                .option("reserve-cost-usd", CommandLine.Kind.DECIMAL, "0.01")
                .option("retry-base-seconds", CommandLine.Kind.DECIMAL, "1")
                .option("retry-max-seconds", CommandLine.Kind.DECIMAL, "16")
                .option("retry-jitter", CommandLine.Kind.DECIMAL, "0.2")
                .option("breaker-failures", CommandLine.Kind.INTEGER, "5")
                .option("breaker-reset-seconds", CommandLine.Kind.DECIMAL, "30")
                .option("preset", CommandLine.Kind.STRING, null)
                .option("metrics", CommandLine.Kind.STRING, null)
                .option("metric-cache", CommandLine.Kind.STRING, null)
                .option("base-url", CommandLine.Kind.STRING, null)
                .option("model", CommandLine.Kind.STRING, null)
                .flag("use-llm")
                .flag("collect-few-shot")
                .option("run-identity", CommandLine.Kind.STRING, null);
    }

    /**
     * Options shared by the evolution commands, which compare stored or generated traces and never
     * measure metrics, spend adapter budget, or display a console report.
     */
    private static CommandLine.Spec evolutionRuntime(CommandLine.Spec spec) {
        return spec.option("store", CommandLine.Kind.STRING, ".assay/store")
                .option("output", CommandLine.Kind.STRING, ".assay/runs")
                .option("source", CommandLine.Kind.STRING, "online", "online", "offline")
                .option("workers", CommandLine.Kind.INTEGER, "1")
                .option("retries", CommandLine.Kind.INTEGER, "0")
                .option("timeout", CommandLine.Kind.DECIMAL, "30");
    }

    private static LlmReviewer reviewer(boolean enabled) {
        if (!enabled) {
            return null;
        }
        OpenAiCompatibleReviewer configured = OpenAiCompatibleReviewer.fromEnvironment();
        if (configured == null) {
            throw new CommandLine.UsageException("--use-llm requires ASSAY_MODEL", 2, false);
        }
        return configured;
    }

    static EvaluationEngine engineFor(
            CommandLine.Namespace args, Results store, String adapterRef, String adapterClass) {
        ProjectAdapter adapter = AdapterLoader.loadProjectAdapter(adapterRef, adapterClass);
        EvaluationBudget budget = new EvaluationBudget(
                args.integerOrNull("max-total-tokens"),
                args.decimalOrNull("max-cost-usd"),
                args.integer("reserve-output-tokens"),
                args.decimal("reserve-cost-usd"));
        RetryPolicy retryPolicy = QueueSupport.retryPolicy(args);
        CircuitBreaker adapterBreaker = breaker(args);
        LlmReviewer reviewer = reviewer(args.flag("use-llm"));
        CircuitBreaker reviewerBreaker = reviewer == null ? CircuitBreaker.disabled() : breaker(args);
        EvaluationSettings settings = EvaluationSettings.builder()
                .workers(args.integer("workers"))
                .retries(args.integer("retries"))
                .timeoutSeconds(args.decimal("timeout"))
                .collectFewShot(args.flag("collect-few-shot"))
                .runIdentity(args.string("run-identity"))
                .listener(EvaluationListener.NOOP)
                .budget(budget)
                .retryPolicy(retryPolicy)
                .adapterBreaker(adapterBreaker)
                .reviewerBreaker(reviewerBreaker)
                .metrics(metrics(args))
                .metricCache(metricCache(args))
                .build();
        return new EvaluationEngine(adapter, store, reviewer, settings);
    }

    private static List<Metric> metrics(CommandLine.Namespace args) {
        String file = args.string("metrics");
        String preset = args.string("preset");
        boolean hasFile = file != null && !file.isBlank();
        boolean hasPreset = preset != null && !preset.isBlank();
        if (hasFile && hasPreset) {
            throw new CommandLine.UsageException("--metrics and --preset are mutually exclusive", 2, true);
        }
        try {
            LlmJudge judge = JudgeOptions.resolve(args);
            return hasFile ? MetricConfig.load(args.path("metrics"), judge) : MetricPresets.resolve(preset);
        } catch (IllegalArgumentException error) {
            throw new CommandLine.UsageException(error.getMessage(), 2, false);
        }
    }

    private static MetricCache metricCache(CommandLine.Namespace args) {
        Path directory = args.path("metric-cache");
        return directory == null ? null : new FileMetricCache(directory);
    }

    private static CircuitBreaker breaker(CommandLine.Namespace args) {
        return new CircuitBreaker(
                args.integer("breaker-failures"),
                Duration.ofMillis(Math.round(args.decimal("breaker-reset-seconds") * 1000)));
    }



    private static int runSuite(CommandLine.Namespace args) {
        try (Results store = Stores.open(args.string("store"))) {
            EvaluationEngine engine = engineFor(args, store, args.string("adapter"), args.string("adapter-class"));
            List<EvalCase> cases = CaseLoader.loadCases(args.path("cases"), args.string("suite"));
            Map<String, Object> summary =
                    engine.runSuite(cases, args.string("suite"), args.string("source"), args.string("run-id"),
                            args.flag("resume"));
            Path output = args.path("output").resolve(String.valueOf(summary.get("run_id")));
            Reporting.writeRunArtifacts(summary, output);
            printSummary(summary);
            ConsoleReport.print(summary, args.string("display"), args.integer("max-display-cases"));
            System.out.println("report: " + output.resolve("report.md"));
            return Values.numberAsInt(summary.get("hard_failures")) > 0
                            || "budget_exhausted".equals(summary.get("status"))
                    ? 1
                    : 0;
        }
    }

    private static int selectTests(CommandLine.Namespace args) {
        TestSelectionService.JsonReviewer reviewer = null;
        if (!"none".equals(args.string("ai-provider"))) {
            reviewer = OpenAiCompatibleReviewer.fromEnvironment();
            if (reviewer == null) {
                throw new CommandLine.UsageException("AI selection requires ASSAY_MODEL", 2, false);
            }
        }
        TestSelection selection =
                TestSelectionService.selectTests(
                        args.path("repository"),
                        args.string("base"),
                        args.string("ai-provider"),
                        args.string("ai-input"),
                        reviewer,
                        args.decimal("confidence-threshold"),
                        null);
        String content = Json.write(selection.toJson(), 2);
        Path output = args.path("output");
        if (output != null) {
            createParent(output);
            AtomicFiles.writeText(output, content + "\n");
        }
        System.out.println(content);
        return selection.humanReviewRequired() ? 2 : 0;
    }

    /** Creates the output file's directory when it has one; a bare filename has none. */
    static void createParent(Path output) {
        Path parent = output.toAbsolutePath().getParent();
        if (parent != null) {
            AtomicFiles.createDirectories(parent);
        }
    }

    private static void printSummary(Map<String, Object> summary) {
        Map<String, Object> printed = new LinkedHashMap<>(summary);
        printed.remove("results");
        System.out.println(Json.write(printed));
    }

}

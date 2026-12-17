package chc;

import chc.cli.AdviseCommand;
import chc.cli.AnalyzeCommand;
import chc.cli.AuditCommand;
import chc.cli.ChangesCommand;
import chc.cli.ClassesCommand;
import chc.cli.DesignCheckCommand;
import chc.cli.ExitTestCommand;
import chc.cli.ExplainCommand;
import chc.cli.GraphCommand;
import chc.cli.HistoryCommand;
import chc.cli.IdcReleaseCommand;
import chc.cli.ReplayCommand;
import chc.cli.ServeCommand;
import chc.cli.ShieldSnapshotsCommand;
import chc.cli.ValidateCommand;
import chc.cli.VhatCheckCommand;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * Top-level CLI entry point.
 *
 * <p>The target repo passed to any subcommand is opened READ-ONLY: JGit read
 * operations and {@code git show <sha>:<path>} only. Nothing checks out,
 * writes to, or creates a worktree in the target repo.
 */
@Command(
    name = "chc",
    mixinStandardHelpOptions = true,
    versionProvider = Chc.ManifestVersion.class,
    description = "Reports, per ordered (client, server) class pair in a Java repo, "
        + "whether historical server changes were hidden from or exposed to the client.",
    subcommands = {
      ClassesCommand.class,
      GraphCommand.class,
      HistoryCommand.class,
      ChangesCommand.class,
      AnalyzeCommand.class,
      ValidateCommand.class,
      AuditCommand.class,
      AdviseCommand.class,
      ReplayCommand.class,
      ExplainCommand.class,
      ExitTestCommand.class,
      IdcReleaseCommand.class,
      VhatCheckCommand.class,
      DesignCheckCommand.class,
      ShieldSnapshotsCommand.class,
      ServeCommand.class
    })
public final class Chc implements Runnable {

  @Override
  public void run() {
    new CommandLine(this).usage(System.out);
  }

  /** Reads the version that Maven writes into the jar manifest, so it always matches pom.xml. */
  static final class ManifestVersion implements CommandLine.IVersionProvider {
    @Override
    public String[] getVersion() {
      String v = Chc.class.getPackage().getImplementationVersion();
      return new String[] {"chc " + (v == null ? "(development build)" : v)};
    }
  }

  public static void main(String[] args) {
    int exitCode = new CommandLine(new Chc()).execute(args);
    System.exit(exitCode);
  }
}

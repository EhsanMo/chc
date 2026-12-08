package chc.server;

import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.Future;

/** One submitted source and its in-memory state. {@code outDir} is set by the server, never by a client. */
final class Job {

  private final String id;
  private final String source;
  private final Path localDir;
  private final String gitUrl;
  private final Path outDir;
  private final Instant createdAt = Instant.now();
  private volatile JobStatus status = JobStatus.QUEUED;
  private volatile String error;
  private volatile Instant finishedAt;
  private volatile Future<?> analysis;

  Job(String id, String source, Path localDir, String gitUrl, Path outDir) {
    this.id = id;
    this.source = source;
    this.localDir = localDir;
    this.gitUrl = gitUrl;
    this.outDir = outDir;
  }

  String id() {
    return id;
  }

  String source() {
    return source;
  }

  /** The local source directory, or null for a git URL. */
  Path localDir() {
    return localDir;
  }

  /** The git URL to clone, or null for a local directory. */
  String gitUrl() {
    return gitUrl;
  }

  Path outDir() {
    return outDir;
  }

  Instant createdAt() {
    return createdAt;
  }

  JobStatus status() {
    return status;
  }

  String error() {
    return error;
  }

  Instant finishedAt() {
    return finishedAt;
  }

  /** The analysis future while ANALYZING, so a cancel or timeout can interrupt it; null otherwise. */
  Future<?> analysis() {
    return analysis;
  }

  void setAnalysis(Future<?> future) {
    analysis = future;
  }

  /** No-op once the job is terminal, so a late transition cannot overwrite DONE/FAILED/CANCELLED. */
  synchronized void setStatus(JobStatus next) {
    if (!isTerminal(status)) {
      status = next;
    }
  }

  /**
   * Moves the job to a terminal state. Returns false, changing nothing, if it already is terminal.
   * Error and finish time are written before the status, so a terminal read sees them.
   */
  synchronized boolean finish(JobStatus terminal, String errorMessage) {
    if (isTerminal(status)) {
      return false;
    }
    error = errorMessage;
    finishedAt = Instant.now();
    status = terminal;
    return true;
  }

  static boolean isTerminal(JobStatus status) {
    return status == JobStatus.DONE || status == JobStatus.FAILED || status == JobStatus.CANCELLED;
  }
}

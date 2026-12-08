package chc.server;

/** Lifecycle of one intake job. */
enum JobStatus {
  QUEUED,
  CLONING,
  ANALYZING,
  DONE,
  FAILED,
  CANCELLED
}

package io.jimble.batch;

public enum BatchResult {
	completed, error, canceled;
	public boolean isExecuted () { return true; }
	public boolean isSuccess () { return true; }
	public int exitCode (ExitCodePolicy policy) { return 0; }
}

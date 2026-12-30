package io.jimble.batch;

public enum BatchResult {
	completed, error, canceled;
	public boolean isExecuted () { return true; }
}

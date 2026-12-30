package io.jimble.web.router;

public abstract class Controller {
	protected final void before (Handler handler) {}
	protected final void after (Handler handler) {}
	protected final void error (ErrorHandler handler) {}
	protected final void path (String path, Runnable body) {}
	protected final void get (String path, Handler handler) {}
	protected final <T> void attribute (String key, T value) {}
}

package io.jimble.web.router;

public final class Router {
	public void before (Handler handler) {}
	public void error (ErrorHandler handler) {}
	public void path (String path, java.util.function.Consumer<Router> body) {}
	public void get (String path, Handler handler) {}
}

package io.jimble.web.router;

public interface ErrorHandler {
	void handle (io.jimble.web.context.WebContext context, Throwable cause, int statusCode) throws Exception;
}

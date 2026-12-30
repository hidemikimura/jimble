package io.jimble.web.router;

public interface Handler {
	void handle (io.jimble.web.context.WebContext context) throws Exception;
}

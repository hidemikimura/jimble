package io.jimble.web.context;

import io.jimble.web.request.Request;

public final class WebContext {
	public Request request () { return null; }
	public Response response () { return null; }

	public static final class Response {
		public Response code (int code) { return this; }
		public Response json (String key, Object value) { return this; }
	}
}

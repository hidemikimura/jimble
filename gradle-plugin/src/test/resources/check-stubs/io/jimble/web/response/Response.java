package io.jimble.web.response;

public final class Response {
	public Response code (int code) { return this; }
	public Response json (String key, Object value) { return this; }
	public Response setResponseHeader (String name, String value) { return this; }
	public boolean isSent () { return false; }
}

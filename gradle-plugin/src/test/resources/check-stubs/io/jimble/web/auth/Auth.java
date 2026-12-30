package io.jimble.web.auth;

import io.jimble.web.context.WebContext;

public final class Auth {
	public static final String REALM = "auth.realm";
	public static void guard (WebContext context) {}
	public static void revoke (long id) {}
	public static void revokeOthers (WebContext context) {}
}

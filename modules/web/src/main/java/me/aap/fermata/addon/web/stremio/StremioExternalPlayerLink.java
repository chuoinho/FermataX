package me.aap.fermata.addon.web.stremio;

import androidx.annotation.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * Extracts the stream URL from a stremio-core Android external-player link
 * ({@code intent://host/path#Intent;...;type=video...;scheme=https;end}). Only the data URI is
 * used; package, component and extras are ignored.
 */
final class StremioExternalPlayerLink {
	private static final String PREFIX = "intent://";
	private static final String FRAGMENT = "#Intent;";
	private static final int MAX_LENGTH = 4096;
	private static final int STREAMING_SERVER_PORT = 11470;

	private StremioExternalPlayerLink() {
	}

	@Nullable
	static String streamUrl(@Nullable String link) {
		if ((link == null) || (link.length() > MAX_LENGTH) ||
				!link.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) return null;
		int hash = link.lastIndexOf(FRAGMENT);
		if (hash < 0) return null;
		String scheme = null;
		String type = null;
		for (String pair : link.substring(hash + FRAGMENT.length()).split(";")) {
			int eq = pair.indexOf('=');
			if (eq <= 0) continue;
			String key = pair.substring(0, eq).toLowerCase(Locale.ROOT);
			if (key.equals("scheme")) scheme = pair.substring(eq + 1).toLowerCase(Locale.ROOT);
			else if (key.equals("type")) type = pair.substring(eq + 1).toLowerCase(Locale.ROOT);
		}
		if ((type == null) || !type.startsWith("video") ||
				!("http".equals(scheme) || "https".equals(scheme))) return null;
		String rest = link.substring(PREFIX.length(), hash);
		int end = rest.length();
		for (char c : new char[]{'/', '?'}) {
			int i = rest.indexOf(c);
			if ((i >= 0) && (i < end)) end = i;
		}
		try {
			// Only the authority is validated: stremio-core's WHATWG paths may hold [ ] { } | that
			// java.net.URI rejects but the player accepts.
			URI uri = new URI(scheme + "://" + rest.substring(0, end));
			String host = uri.getHost();
			if ((host == null) || host.isEmpty()) return null;
			// stremio-core always writes scheme=https; the streaming server (port 11470) serves http.
			if (isLoopback(host) || (uri.getPort() == STREAMING_SERVER_PORT)) scheme = "http";
			return scheme + "://" + rest;
		} catch (URISyntaxException ignored) {
			return null;
		}
	}

	private static boolean isLoopback(String host) {
		return host.equals("127.0.0.1") || host.equalsIgnoreCase("localhost") ||
				host.equals("[::1]");
	}
}

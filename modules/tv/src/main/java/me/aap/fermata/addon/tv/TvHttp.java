package me.aap.fermata.addon.tv;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * HTTP GET for IPTV portal APIs (Xtream, Stalker). Redirects are followed by hand, because
 * HttpURLConnection does not follow http/https switches, and credentials never leave the origin
 * they were meant for.
 */
public final class TvHttp {
	public static final int MAX_REDIRECTS = 5;
	private static final Set<String> SENSITIVE_HEADERS = Set.of(
			"authorization", "cookie", "origin", "referer");

	private TvHttp() {
	}

	/**
	 * @param timeoutSeconds connect and read timeout; 0 or less keeps the platform default
	 * @param tracker receives every connection opened, e.g. to disconnect it on cancel
	 * @return the connection of the final hop; its response code has been read
	 */
	public static HttpURLConnection open(URI initial, Map<String, String> headers,
			int timeoutSeconds, @Nullable Consumer<HttpURLConnection> tracker) throws IOException {
		URI current = initial;
		boolean includeSensitive = true;
		for (int redirects = 0; ; redirects++) {
			URL url = validate(current);
			HttpURLConnection connection = (HttpURLConnection) url.openConnection();
			if (tracker != null) tracker.accept(connection);
			try {
				connection.setRequestMethod("GET");
				connection.setInstanceFollowRedirects(false);
				for (Map.Entry<String, String> header : headers.entrySet()) {
					if (includeSensitive || !isSensitive(header.getKey())) {
						connection.setRequestProperty(header.getKey(), header.getValue());
					}
				}
				if (timeoutSeconds > 0) {
					int millis = (int) Math.min(Integer.MAX_VALUE, timeoutSeconds * 1000L);
					connection.setConnectTimeout(millis);
					connection.setReadTimeout(millis);
				}
				int status = connection.getResponseCode();
				if (!isRedirect(status)) return connection;
				if (redirects >= MAX_REDIRECTS) throw new IOException("Too many redirects");
				String location = connection.getHeaderField("Location");
				if ((location == null) || location.isBlank()) {
					throw new IOException("Redirect did not include a destination");
				}
				URI next;
				try {
					next = current.resolve(location.trim());
				} catch (IllegalArgumentException ex) {
					throw new IOException("Redirect destination is invalid", ex);
				}
				includeSensitive &= sameOrigin(url, validate(next));
				close(connection.getErrorStream());
				connection.disconnect();
				current = next;
			} catch (IOException | RuntimeException ex) {
				connection.disconnect();
				throw ex;
			}
		}
	}

	public static InputStream decode(InputStream input, @Nullable CharSequence encoding)
			throws IOException {
		if (encoding == null) return input;
		String normalized = encoding.toString().toLowerCase(Locale.ROOT);
		if (normalized.contains("gzip")) return new GZIPInputStream(input);
		if (normalized.contains("deflate")) return new InflaterInputStream(input);
		throw new IOException("Unsupported content encoding: " + encoding);
	}

	public static void close(@Nullable InputStream input) throws IOException {
		if (input != null) input.close();
	}

	private static boolean isRedirect(int status) {
		return (status == HttpURLConnection.HTTP_MOVED_PERM) ||
				(status == HttpURLConnection.HTTP_MOVED_TEMP) ||
				(status == HttpURLConnection.HTTP_SEE_OTHER) || (status == 307) || (status == 308);
	}

	public static boolean isSensitive(String name) {
		return SENSITIVE_HEADERS.contains(name.toLowerCase(Locale.ROOT));
	}

	/** False when either side is not a valid http(s) URL, so credentials stay put. */
	public static boolean sameOrigin(URI first, URI second) {
		try {
			return sameOrigin(validate(first), validate(second));
		} catch (IOException ex) {
			return false;
		}
	}

	private static boolean sameOrigin(URL first, URL second) {
		return first.getProtocol().equalsIgnoreCase(second.getProtocol()) &&
				first.getHost().equalsIgnoreCase(second.getHost()) &&
				(first.getPort() < 0 ? first.getDefaultPort() : first.getPort()) ==
						(second.getPort() < 0 ? second.getDefaultPort() : second.getPort());
	}

	/** Uses URL, not URI, for the host: URI rejects the underscores some panel hosts have. */
	private static URL validate(URI uri) throws IOException {
		URL url;
		try {
			url = new URL(uri.toString());
		} catch (IOException | IllegalArgumentException ex) {
			throw new IOException("Request destination is invalid", ex);
		}
		String protocol = url.getProtocol();
		if (url.getHost().isEmpty() || (url.getUserInfo() != null) ||
				(!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol))) {
			throw new IOException("Request destination is invalid");
		}
		return url;
	}
}

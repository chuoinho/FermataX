package me.aap.fermata.addon.tv.stalker;

import android.net.Uri;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

import me.aap.utils.app.App;
import me.aap.utils.async.FutureSupplier;

final class StalkerHttpClient {
	private static final String JS_REQUEST = "1-xml";
	private static final int MAX_REDIRECTS = 5;
	private static final int MAX_CATALOG_PAGES = 1000;
	private static final Set<String> SENSITIVE_HEADERS = Set.of(
			"authorization", "cookie", "origin", "referer");
	private final StalkerAccount account;
	private final StalkerJsonParser parser = new StalkerJsonParser();
	private final StalkerErrorMapper errors;
	/** Guards endpoint and token only; network calls run outside it except (re)authentication. */
	private final Object sessionLock = new Object();
	/** Connection of the task running on the current thread, so cancel() closes the right one. */
	private final ThreadLocal<AtomicReference<HttpURLConnection>> taskConnection =
			new ThreadLocal<>();
	private String endpoint;
	private String token;
	private volatile int lastStatusCode;

	StalkerHttpClient(StalkerAccount account, android.content.Context context) {
		this.account = account;
		errors = new StalkerErrorMapper(account, context);
	}

	FutureSupplier<Void> validate() {
		return task(() -> {
			ensureSession();
			request("itv", "get_genres", Map.of(), parser::parseCategories);
			return null;
		});
	}

	FutureSupplier<Void> authenticate() {
		return task(() -> {
			ensureSession();
			return null;
		});
	}

	FutureSupplier<List<StalkerCategory>> getCategories() {
		return task(() -> {
			ensureSession();
			return request("itv", "get_genres", Map.of(), parser::parseCategories);
		});
	}

	FutureSupplier<List<StalkerChannel>> getChannels() {
		return task(() -> {
			ensureSession();
			return request("itv", "get_all_channels", Map.of(), parser::parseChannels);
		});
	}

	FutureSupplier<List<StalkerCategory>> getVodCategories() {
		return task(() -> {
			ensureSession();
			return request("vod", "get_categories", Map.of(), parser::parseCategories);
		});
	}

	FutureSupplier<List<StalkerCategory>> getSeriesCategories() {
		return task(() -> {
			ensureSession();
			try {
				List<StalkerCategory> categories = request("series", "get_categories", Map.of(),
						parser::parseCategories);
				if (!categories.isEmpty()) return categories;
			} catch (IOException unsupported) {
				// Older Ministra portals expose series under the VOD category catalog.
			}
			return request("vod", "get_categories", Map.of(), parser::parseCategories);
		});
	}

	FutureSupplier<List<StalkerVod>> getVod(String categoryId) {
		return task(() -> {
			ensureSession();
			return loadPages(1, page -> request("vod", "get_ordered_list",
					catalogParams(categoryId, page), parser::parseVodPage));
		});
	}

	FutureSupplier<List<StalkerSeries>> getSeries(String categoryId) {
		return task(() -> {
			ensureSession();
			return loadPages(1, page -> request("series", "get_ordered_list",
					catalogParams(categoryId, page), parser::parseSeriesPage));
		});
	}

	FutureSupplier<List<StalkerSeason>> getSeasons(String seriesId) {
		return task(() -> {
			ensureSession();
			return loadPages(1, page -> {
				Map<String, String> params = new LinkedHashMap<>();
				params.put("movie_id", seriesId);
				params.put("p", String.valueOf(page));
				return request("series", "get_ordered_list", params, parser::parseSeasonPage);
			});
		});
	}

	FutureSupplier<List<StalkerEpgProgram>> getEpg(String channelId) {
		return task(() -> {
			ensureSession();
			Map<String, StalkerEpgProgram> programs = new LinkedHashMap<>();
			IOException failure = null;
			boolean success = false;
			Calendar day = Calendar.getInstance();
			for (int offset = -1; offset <= 0; offset++) {
				Calendar date = (Calendar) day.clone();
				date.add(Calendar.DAY_OF_MONTH, offset);
				try {
					List<StalkerEpgProgram> values = loadEpgDate(channelId,
							new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(date.getTime()));
					mergePrograms(programs, values);
					success = true;
				} catch (IOException error) {
					failure = error;
				}
			}
			try {
				Map<String, String> params = new LinkedHashMap<>();
				params.put("ch_id", channelId);
				params.put("size", "32");
				mergePrograms(programs, request("itv", "get_short_epg", params,
						input -> parser.parseEpgPage(input, channelId)).items());
				success = true;
			} catch (IOException error) {
				failure = error;
			}
			if (!success && (failure != null)) throw failure;
			List<StalkerEpgProgram> result = new ArrayList<>(programs.values());
			result.sort((first, second) -> Long.compare(first.startTime(), second.startTime()));
			return result;
		});
	}

	FutureSupplier<StalkerPlaybackLink> createLink(String command) {
		return createLink("itv", command, "", "");
	}

	FutureSupplier<StalkerPlaybackLink> createVodLink(String command, String series) {
		return createLink("vod", command, series, "undefined");
	}

	FutureSupplier<StalkerPlaybackLink> createArchiveLink(String programId) {
		return createLink("tv_archive", "auto /media/" + programId + ".mpg", "",
				"undefined");
	}

	FutureSupplier<StalkerProbeResult> probe(StalkerPlaybackLink link) {
		return task(() -> executeProbe(link));
	}

	int getLastStatusCode() {
		return lastStatusCode;
	}

	void resetSession() {
		synchronized (sessionLock) {
			token = null;
			endpoint = null;
		}
	}

	private <T> FutureSupplier<T> task(Task<T> task) {
		AtomicReference<HttpURLConnection> active = new AtomicReference<>();
		FutureSupplier<T> future = App.get().getExecutor().submitTask(() -> {
			taskConnection.set(active);
			try {
				return task.run();
			} catch (Throwable error) {
				throw errors.map(error);
			} finally {
				taskConnection.remove();
			}
		});
		future.onCancel(() -> {
			HttpURLConnection connection = active.getAndSet(null);
			if (connection != null) connection.disconnect();
		});
		return future;
	}

	private void ensureSession() throws IOException {
		synchronized (sessionLock) {
			if ((endpoint != null) && (token != null)) return;
			IOException last = null;
			for (String candidate : account.getEndpointCandidates()) {
				try {
					String newToken = handshake(candidate);
					endpoint = candidate;
					token = newToken;
					loadProfile();
					return;
				} catch (IOException ex) {
					last = ex;
					endpoint = null;
					token = null;
				}
			}
			if (last != null) throw last;
			throw new IOException("Stalker portal URL is invalid");
		}
	}

	/**
	 * Handshakes again unless another task already replaced the rejected token.
	 * @return {endpoint, token} to retry with
	 */
	private String[] refreshSession(String rejectedEndpoint, @Nullable String rejectedToken,
			boolean reloadProfile) throws IOException {
		synchronized (sessionLock) {
			if ((token != null) && !token.equals(rejectedToken)) return new String[]{endpoint, token};
			String current = (endpoint != null) ? endpoint : rejectedEndpoint;
			token = null;
			String newToken = handshake(current);
			endpoint = current;
			token = newToken;
			if (reloadProfile) loadProfile();
			return new String[]{endpoint, token};
		}
	}

	private String handshake(String candidate) throws IOException {
		Map<String, String> params = new LinkedHashMap<>();
		params.put("type", "stb");
		params.put("action", "handshake");
		params.put("prehash", "0");
		params.put("token", "");
		params.put("JsHttpRequest", JS_REQUEST);
		return execute(candidate, params, null, parser::parseToken);
	}

	private void loadProfile() throws IOException {
		Map<String, String> params = new LinkedHashMap<>();
		params.put("hd", "1");
		params.put("ver", "ImageDescription: 0.2.18-r23-254; ImageDate: 18 Mar 2021; " +
				"PORTAL version: 5.6.6; API Version: JS API version: 343; STB API version: 146");
		params.put("num_banks", "2");
		params.put("stb_type", "MAG254");
		params.put("client_type", "STB");
		params.put("image_version", "218");
		params.put("video_out", "hdmi");
		params.put("auth_second_step", "1");
		params.put("hw_version", "2.6-IB-00");
		params.put("not_valid_token", "0");
		params.put("api_signature", "262");
		if (account.getSerial() != null) params.put("sn", account.getSerial());
		if (account.getDeviceId() != null) {
			params.put("device_id", account.getDeviceId());
			params.put("device_id2", account.getDeviceId());
		}
		params.put("metrics", profileMetrics());
		request("stb", "get_profile", params, input -> {
			parser.requireProfile(input);
			return null;
		});
	}

	private String profileMetrics() {
		return "{\"mac\":\"" + json(account.getMac()) + "\",\"sn\":\"" +
				json(account.getSerial()) + "\",\"model\":\"MAG254\",\"type\":\"STB\"," +
				"\"uid\":\"" + json(account.getDeviceId()) + "\"}";
	}

	private FutureSupplier<StalkerPlaybackLink> createLink(String type, String command,
			String series, String forcedStorage) {
		return task(() -> {
			ensureSession();
			Map<String, String> params = new LinkedHashMap<>();
			params.put("cmd", command);
			params.put("series", series);
			params.put("forced_storage", forcedStorage);
			params.put("disable_ad", "0");
			params.put("download", "0");
			return request(type, "create_link", params,
					input -> parser.parseLink(input, playbackHeaders()));
		});
	}

	private List<StalkerEpgProgram> loadEpgDate(String channelId, String date)
			throws IOException {
		return loadPages(0, page -> {
			Map<String, String> params = new LinkedHashMap<>();
			params.put("ch_id", channelId);
			params.put("date", date);
			params.put("p", String.valueOf(page));
			return request("epg", "get_simple_data_table", params,
					input -> parser.parseEpgPage(input, channelId));
		});
	}

	private static Map<String, String> catalogParams(String categoryId, int page) {
		Map<String, String> params = new LinkedHashMap<>();
		if ((categoryId != null) && !categoryId.isBlank()) params.put("category", categoryId);
		params.put("p", String.valueOf(page));
		return params;
	}

	private static <T> List<T> loadPages(int firstPage, PageLoader<T> loader)
			throws IOException {
		List<T> result = new ArrayList<>();
		Set<T> seen = new HashSet<>();
		for (int page = firstPage, count = 0; count < MAX_CATALOG_PAGES; page++, count++) {
			StalkerPage<T> response = loader.load(page);
			List<T> items = response.items();
			if (items.isEmpty()) break;
			int before = result.size();
			for (T item : items) {
				if (seen.add(item)) result.add(item);
			}
			if (result.size() == before) break;
			if ((response.totalItems() > 0) && (result.size() >= response.totalItems())) break;
			if ((response.maxPageItems() > 0) && (items.size() < response.maxPageItems())) break;
		}
		return result;
	}

	private static void mergePrograms(Map<String, StalkerEpgProgram> target,
			List<StalkerEpgProgram> programs) {
		for (StalkerEpgProgram program : programs) {
			String key = program.id() + ':' + program.startTime() + ':' + program.endTime();
			target.putIfAbsent(key, program);
		}
	}

	private static String json(@Nullable String value) {
		if (value == null) return "";
		StringBuilder escaped = new StringBuilder(value.length());
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if ((c == '\\') || (c == '"')) escaped.append('\\');
			if (c >= 0x20) escaped.append(c);
		}
		return escaped.toString();
	}

	private <T> T request(String type, String action, Map<String, String> extra,
			ResponseParser<T> responseParser) throws IOException {
		Map<String, String> params = new LinkedHashMap<>();
		params.put("type", type);
		params.put("action", action);
		params.putAll(extra);
		params.put("JsHttpRequest", JS_REQUEST);
		String currentEndpoint;
		String currentToken;
		synchronized (sessionLock) {
			if ((endpoint == null) || (token == null)) ensureSession(); // reset by another task
			currentEndpoint = endpoint;
			currentToken = token;
		}
		boolean reloadProfile = !("stb".equals(type) && "get_profile".equals(action));
		try {
			return execute(currentEndpoint, params, currentToken, responseParser);
		} catch (StalkerErrorMapper.HttpStatusException status) {
			if ((status.status != HttpURLConnection.HTTP_UNAUTHORIZED) &&
					(status.status != HttpURLConnection.HTTP_FORBIDDEN)) throw status;
		} catch (IOException failure) {
			String message = failure.getMessage();
			if ((message == null) || !message.toLowerCase(Locale.ROOT).contains("token")) {
				throw failure;
			}
		}
		String[] session = refreshSession(currentEndpoint, currentToken, reloadProfile);
		return execute(session[0], params, session[1], responseParser);
	}

	private <T> T execute(String endpoint, Map<String, String> params, @Nullable String token,
			ResponseParser<T> responseParser) throws IOException {
		Uri.Builder builder = Uri.parse(endpoint).buildUpon();
		for (Map.Entry<String, String> param : params.entrySet()) {
			builder.appendQueryParameter(param.getKey(), param.getValue());
		}
		Map<String, String> headers = new LinkedHashMap<>();
		headers.put("Accept", "application/json, text/javascript, */*; q=0.01");
		headers.put("Accept-Encoding", "gzip, deflate");
		headers.put("User-Agent", account.getUserAgent());
		headers.put("X-User-Agent", "Model: MAG254; Link: Ethernet");
		headers.put("Cookie", account.cookie());
		headers.put("Referer", account.getPortalReferer());
		if (token != null) headers.put("Authorization", "Bearer " + token);

		HttpURLConnection connection = open(URI.create(builder.build().toString()), headers);
		try {
			int status = connection.getResponseCode();
			if (status != HttpURLConnection.HTTP_OK) {
				close(connection.getErrorStream());
				throw new StalkerErrorMapper.HttpStatusException(status,
						connection.getResponseMessage());
			}
			InputStream payload = connection.getInputStream();
			if (payload == null) throw new IOException("Stalker portal returned an empty response");
			try (InputStream input = decode(payload, connection.getContentEncoding())) {
				return responseParser.parse(input);
			}
		} finally {
			disconnect(connection);
		}
	}

	private StalkerProbeResult executeProbe(StalkerPlaybackLink link) throws IOException {
		Map<String, String> headers = new LinkedHashMap<>(link.headers());
		headers.putIfAbsent("User-Agent", account.getUserAgent());
		headers.put("Accept", "*/*");
		headers.put("Range", "bytes=0-0");
		HttpURLConnection connection = open(link.uri(), headers);
		try {
			int status = connection.getResponseCode();
			if ((status != HttpURLConnection.HTTP_OK) &&
					(status != HttpURLConnection.HTTP_PARTIAL)) {
				close(connection.getErrorStream());
				throw new StalkerErrorMapper.HttpStatusException(status,
						connection.getResponseMessage());
			}
			InputStream payload = connection.getInputStream();
			if (payload == null) throw new IOException("Stalker stream returned an empty response");
			try (InputStream input = payload) {
				input.read();
			}
			return new StalkerProbeResult(status);
		} finally {
			disconnect(connection);
		}
	}

	private HttpURLConnection open(URI initial, Map<String, String> headers)
			throws IOException {
		URI current = initial;
		boolean includeSensitive = true;
		for (int redirects = 0; ; redirects++) {
			validateHttpUri(current);
			HttpURLConnection connection = (HttpURLConnection) new URL(current.toString())
					.openConnection();
			track(connection);
			try {
				connection.setRequestMethod("GET");
				connection.setInstanceFollowRedirects(false);
				for (Map.Entry<String, String> header : headers.entrySet()) {
					if (includeSensitive || !isSensitive(header.getKey())) {
						connection.setRequestProperty(header.getKey(), header.getValue());
					}
				}
				applyTimeout(connection);
				int status = connection.getResponseCode();
				lastStatusCode = status;
				if (!isRedirect(status)) return connection;
				if (redirects >= MAX_REDIRECTS) {
					throw new IOException("Stalker request exceeded the redirect limit");
				}
				String location = connection.getHeaderField("Location");
				if ((location == null) || location.isBlank()) {
					throw new IOException("Stalker redirect did not include a destination");
				}
				URI next;
				try {
					next = current.resolve(location);
				} catch (IllegalArgumentException ex) {
					throw new IOException("Stalker redirect destination is invalid", ex);
				}
				validateHttpUri(next);
				includeSensitive &= sameOrigin(current, next);
				close(connection.getErrorStream());
				close(connection.getInputStream());
				disconnect(connection);
				current = next;
			} catch (IOException | RuntimeException ex) {
				disconnect(connection);
				throw ex;
			}
		}
	}

	private void applyTimeout(HttpURLConnection connection) {
		int timeout = account.getResponseTimeout();
		if (timeout <= 0) return;
		int millis = (int) Math.min(Integer.MAX_VALUE, timeout * 1000L);
		connection.setConnectTimeout(millis);
		connection.setReadTimeout(millis);
	}

	private void track(HttpURLConnection connection) {
		AtomicReference<HttpURLConnection> active = taskConnection.get();
		if (active != null) active.set(connection);
	}

	private void disconnect(HttpURLConnection connection) {
		AtomicReference<HttpURLConnection> active = taskConnection.get();
		if (active != null) active.compareAndSet(connection, null);
		connection.disconnect();
	}

	private static boolean isRedirect(int status) {
		return (status == HttpURLConnection.HTTP_MOVED_PERM) ||
				(status == HttpURLConnection.HTTP_MOVED_TEMP) ||
				(status == HttpURLConnection.HTTP_SEE_OTHER) || (status == 307) || (status == 308);
	}

	private static boolean isSensitive(String name) {
		return SENSITIVE_HEADERS.contains(name.toLowerCase(Locale.ROOT));
	}

	private static boolean sameOrigin(URI first, URI second) {
		return first.getScheme().equalsIgnoreCase(second.getScheme()) &&
				first.getHost().equalsIgnoreCase(second.getHost()) &&
				(effectivePort(first) == effectivePort(second));
	}

	private static int effectivePort(URI uri) {
		if (uri.getPort() >= 0) return uri.getPort();
		return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
	}

	private static void validateHttpUri(URI uri) throws IOException {
		String scheme = uri.getScheme();
		if ((uri.getHost() == null) || (uri.getRawUserInfo() != null) ||
				(!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
			throw new IOException("Stalker request destination is invalid");
		}
	}

	private Map<String, String> playbackHeaders() {
		Map<String, String> headers = new LinkedHashMap<>();
		headers.put("User-Agent", account.getUserAgent());
		headers.put("Cookie", account.cookie());
		headers.put("Referer", account.getPortalReferer());
		return headers;
	}

	private static InputStream decode(InputStream input, @Nullable String encoding)
			throws IOException {
		if (encoding == null) return input;
		String normalized = encoding.toLowerCase(Locale.ROOT);
		if (normalized.contains("gzip")) return new GZIPInputStream(input);
		if (normalized.contains("deflate")) return new InflaterInputStream(input);
		throw new IOException("Unsupported Stalker content encoding: " + encoding);
	}

	private static void close(@Nullable InputStream input) throws IOException {
		if (input != null) input.close();
	}

	@FunctionalInterface
	private interface Task<T> {
		T run() throws Exception;
	}

	@FunctionalInterface
	private interface ResponseParser<T> {
		T parse(InputStream input) throws IOException;
	}

	@FunctionalInterface
	private interface PageLoader<T> {
		StalkerPage<T> load(int page) throws IOException;
	}
}

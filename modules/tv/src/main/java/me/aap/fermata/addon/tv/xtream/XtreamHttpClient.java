package me.aap.fermata.addon.tv.xtream;

import static me.aap.utils.async.Completed.failed;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

import me.aap.fermata.addon.tv.TvHttp;
import me.aap.utils.app.App;
import me.aap.utils.async.FutureSupplier;

final class XtreamHttpClient {
	private final XtreamAccount account;
	private final XtreamErrorMapper errors;

	XtreamHttpClient(XtreamAccount account, XtreamErrorMapper errors) {
		this.account = account;
		this.errors = errors;
	}

	<T> FutureSupplier<T> get(@Nullable String action,
													 @Nullable Map<String, String> extraParams,
													 ResponseParser<T> parser) {
		URI requestUri;

		try {
			requestUri = URI.create(account.buildPlayerApiUrl(action, extraParams));
		} catch (IllegalArgumentException ex) {
			return failed(errors.map(ex));
		}

		return App.get().getExecutor().submitTask(() -> {
			HttpURLConnection connection = null;

			try {
				Map<String, String> headers = new LinkedHashMap<>();
				headers.put("Accept-Encoding", "gzip, deflate");
				String userAgent = account.getUserAgent();
				if (userAgent != null) headers.put("User-Agent", userAgent);
				connection = TvHttp.open(requestUri, headers, account.getResponseTimeout(), null);
				int status = connection.getResponseCode();
				if (status != HttpURLConnection.HTTP_OK) {
					TvHttp.close(connection.getErrorStream());
					throw errors.httpStatus(status, connection.getResponseMessage());
				}

				InputStream payload = connection.getInputStream();
				if (payload == null) throw new IOException("Xtream response is empty");
				try (InputStream in = TvHttp.decode(payload, connection.getContentEncoding())) {
					return parser.parse(in);
				}
			} catch (Throwable ex) {
				throw errors.map(ex);
			} finally {
				if (connection != null) connection.disconnect();
			}
		});
	}

	interface ResponseParser<T> {
		T parse(InputStream in) throws IOException;
	}
}

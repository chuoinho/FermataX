package me.aap.fermata.engine.exoplayer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import androidx.media3.common.PlaybackException;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.HttpDataSource;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.Collections;
import java.util.Map;

import org.junit.Test;

/** Release builds obfuscate exception classes, so engine errors must log stable codes (#861). */
public class ExoErrorDetailsTest {

	@Test
	public void recordsErrorCodeAndHttpStatus() {
		DataSpec spec = null; // Uri is unavailable without Robolectric; the spec is not inspected.
		HttpDataSource.InvalidResponseCodeException http =
				new HttpDataSource.InvalidResponseCodeException(403, "Forbidden", null,
						Collections.emptyMap(), spec, new byte[0]);
		PlaybackException err = new PlaybackException("load failed", http,
				PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS);

		Map<String, Object> details = ExoPlayerEngine.errorDetails(err);

		assertEquals("ERROR_CODE_IO_BAD_HTTP_STATUS", details.get("error_code"));
		assertEquals(403, details.get("status"));
	}

	@Test
	public void recordsPlatformCauseChainWithoutMessages() {
		IOException io = new IOException("http://secret.invalid/?password=x",
				new SocketTimeoutException("timeout"));
		PlaybackException err = new PlaybackException("x", io,
				PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT);

		Map<String, Object> details = ExoPlayerEngine.errorDetails(err);

		assertEquals("ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT", details.get("error_code"));
		assertEquals("IOException>SocketTimeoutException", details.get("failure"));
		assertFalse(details.containsKey("status"));
	}
}

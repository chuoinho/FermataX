package me.aap.fermata.addon.web.stremio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class StremioExternalPlayerLinkTest {
	@Test
	public void parsesChooseLink() {
		assertEquals("https://real-debrid.example/d/abc/movie.mkv", StremioExternalPlayerLink.streamUrl(
				"intent://real-debrid.example/d/abc/movie.mkv#Intent;type=video/any;scheme=https;end"));
	}

	@Test
	public void parsesVlcLink() {
		assertEquals("https://h.example/a.mkv", StremioExternalPlayerLink.streamUrl(
				"intent://h.example/a.mkv#Intent;package=org.videolan.vlc;type=video;scheme=https;end"));
	}

	@Test
	public void loopbackBecomesHttp() {
		assertEquals("http://127.0.0.1:11470/hash/0", StremioExternalPlayerLink.streamUrl(
				"intent://127.0.0.1:11470/hash/0#Intent;type=video/any;scheme=https;end"));
		assertEquals("http://localhost:11470/x", StremioExternalPlayerLink.streamUrl(
				"intent://localhost:11470/x#Intent;type=video;scheme=https;end"));
		assertEquals("http://[::1]:11470/x", StremioExternalPlayerLink.streamUrl(
				"intent://[::1]:11470/x#Intent;type=video;scheme=https;end"));
	}

	@Test
	public void acceptsWhatwgPathCharacters() {
		assertEquals("https://h.example/dl/Movie%20[1080p]{x}|y.mkv", StremioExternalPlayerLink.streamUrl(
				"intent://h.example/dl/Movie%20[1080p]{x}|y.mkv#Intent;type=video;scheme=https;end"));
	}

	@Test
	public void streamingServerPortBecomesHttp() {
		assertEquals("http://192.168.1.5:11470/hash/0", StremioExternalPlayerLink.streamUrl(
				"intent://192.168.1.5:11470/hash/0#Intent;type=video/any;scheme=https;end"));
	}

	@Test
	public void keepsEncodedQuery() {
		assertEquals("https://h.example/a%20b.mkv?token=x%2Fy", StremioExternalPlayerLink.streamUrl(
				"intent://h.example/a%20b.mkv?token=x%2Fy#Intent;type=video;scheme=https;end"));
	}

	@Test
	public void ignoresUnknownKeys() {
		assertEquals("https://h.example/a.mkv", StremioExternalPlayerLink.streamUrl(
				"intent://h.example/a.mkv#Intent;S.title=x;TYPE=video/any;SCHEME=https;end"));
	}

	@Test
	public void rejectsUnsafeOrMalformed() {
		String[] links = {null, "", "https://h.example/a.mkv",
				"intent://h.example/a.mkv",
				"intent://h.example/a.mkv#Intent;type=video;end",
				"intent://h.example/a.mkv#Intent;type=audio/any;scheme=https;end",
				"intent://h.example/a#Intent;type=video;scheme=javascript;end",
				"intent:///etc/passwd#Intent;type=video;scheme=file;end",
				"intent://#Intent;type=video;scheme=https;end",
				"intent://h.example/" + "a".repeat(4100) + "#Intent;type=video;scheme=https;end",
				"intent://h ex/%%#Intent;type=video;scheme=https;end"};
		for (String l : links) assertNull(l, StremioExternalPlayerLink.streamUrl(l));
	}
}

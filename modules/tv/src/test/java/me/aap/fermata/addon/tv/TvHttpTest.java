package me.aap.fermata.addon.tv;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.zip.GZIPOutputStream;

import org.junit.After;
import org.junit.Test;

public class TvHttpTest {
	private static final Map<String, String> HEADERS = Map.of(
			"Cookie", "mac=00:1A:79:00:00:01", "Authorization", "Bearer secret",
			"Referer", "http://portal/", "User-Agent", "MAG254");
	private final Server portal = new Server();
	private final Server cdn = new Server();

	@After
	public void stop() throws IOException {
		portal.close();
		cdn.close();
	}

	@Test
	public void crossOriginRedirectDropsCredentials() throws Exception {
		portal.handler = path -> "302 " + cdn.url("/live.ts");
		cdn.handler = path -> "200 ok";

		HttpURLConnection c = TvHttp.open(URI.create(portal.url("/play")), HEADERS, 5, null);
		c.disconnect();

		Map<String, String> seen = cdn.lastHeaders;
		assertNull(seen.get("cookie"));
		assertNull(seen.get("authorization"));
		assertNull(seen.get("referer"));
		assertEquals("MAG254", seen.get("user-agent"));
		assertEquals("Bearer secret", portal.lastHeaders.get("authorization"));
	}

	@Test
	public void sameOriginRedirectKeepsCredentials() throws Exception {
		portal.handler = path -> path.equals("/a") ? "302 /b" : "200 ok";

		HttpURLConnection c = TvHttp.open(URI.create(portal.url("/a")), HEADERS, 5, null);
		assertEquals(200, c.getResponseCode());
		assertEquals(portal.url("/b"), c.getURL().toString());
		c.disconnect();

		assertEquals("mac=00:1A:79:00:00:01", portal.lastHeaders.get("cookie"));
	}

	@Test
	public void rejectsNonHttpRedirectAndEndlessRedirects() {
		portal.handler = path -> "302 file:///etc/passwd";
		assertThrows(IOException.class,
				() -> TvHttp.open(URI.create(portal.url("/a")), HEADERS, 5, null));

		portal.handler = path -> "302 /loop";
		assertThrows(IOException.class,
				() -> TvHttp.open(URI.create(portal.url("/a")), HEADERS, 5, null));
		assertThrows(IOException.class,
				() -> TvHttp.open(URI.create("ftp://example.invalid/a"), HEADERS, 5, null));
	}

	@Test
	public void acceptsHostWithUnderscore() {
		IOException err = assertThrows(IOException.class, () -> TvHttp.open(
				URI.create("http://my_panel.invalid/player_api.php"), HEADERS, 2, null));
		assertTrue(err.toString(), err instanceof java.net.UnknownHostException);
	}

	@Test
	public void decodesGzipAndRejectsUnknownEncoding() throws Exception {
		ByteArrayOutputStream gz = new ByteArrayOutputStream();
		try (GZIPOutputStream out = new GZIPOutputStream(gz)) {
			out.write("hello".getBytes(UTF_8));
		}
		try (InputStream in = TvHttp.decode(new java.io.ByteArrayInputStream(gz.toByteArray()),
				"gzip")) {
			assertEquals("hello", new String(in.readAllBytes(), UTF_8));
		}
		assertThrows(IOException.class,
				() -> TvHttp.decode(new java.io.ByteArrayInputStream(new byte[0]), "br"));
	}

	/** Answers "200 body" or "302 location" from the handler for each request path. */
	private static final class Server implements AutoCloseable {
		private final ServerSocket socket;
		volatile Function<String, String> handler = path -> "404 ";
		volatile Map<String, String> lastHeaders = Map.of();

		Server() {
			try {
				socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
			} catch (IOException ex) {
				throw new AssertionError(ex);
			}
			Thread t = new Thread(() -> {
				while (!socket.isClosed()) {
					try (Socket s = socket.accept()) {
						serve(s);
					} catch (IOException ignored) {
						// Closed.
					}
				}
			});
			t.setDaemon(true);
			t.start();
		}

		String url(String path) {
			return "http://127.0.0.1:" + socket.getLocalPort() + path;
		}

		private void serve(Socket s) throws IOException {
			BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), ISO_8859_1));
			String line = in.readLine();
			if (line == null) return;
			Map<String, String> headers = new ConcurrentHashMap<>();
			for (String h; ((h = in.readLine()) != null) && !h.isEmpty(); ) {
				int i = h.indexOf(':');
				if (i > 0) headers.put(h.substring(0, i).trim().toLowerCase(Locale.ROOT),
						h.substring(i + 1).trim());
			}
			lastHeaders = headers;
			String reply = handler.apply(line.split(" ")[1]);
			int sp = reply.indexOf(' ');
			int status = Integer.parseInt(reply.substring(0, sp));
			String rest = reply.substring(sp + 1);
			byte[] body = (status == 302) ? new byte[0] : rest.getBytes(UTF_8);
			String head = "HTTP/1.1 " + status + " X\r\nContent-Length: " + body.length +
					((status == 302) ? "\r\nLocation: " + rest : "") + "\r\nConnection: close\r\n\r\n";
			OutputStream out = s.getOutputStream();
			out.write(head.getBytes(ISO_8859_1));
			out.write(body);
			out.flush();
		}

		@Override
		public void close() throws IOException {
			socket.close();
		}
	}
}

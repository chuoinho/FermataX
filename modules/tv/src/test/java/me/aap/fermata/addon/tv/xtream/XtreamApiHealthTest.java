package me.aap.fermata.addon.tv.xtream;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutionException;

import me.aap.fermata.FermataApplication;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Source validation must only reject accounts that are certainly unusable (#861). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = FermataApplication.class)
public class XtreamApiHealthTest {
	private ServerSocket server;
	private volatile String userInfo;

	@Before
	public void start() throws IOException {
		server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
		Thread t = new Thread(() -> {
			while (!server.isClosed()) {
				try (Socket s = server.accept()) {
					serve(s);
				} catch (IOException ignored) {
					// Closed by the test or by the client.
				}
			}
		}, "xtream-mock");
		t.setDaemon(true);
		t.start();
	}

	@After
	public void stop() throws IOException {
		server.close();
	}

	@Test
	public void acceptsAuthenticatedAccountWhenStreamsAndCatalogFail() throws Exception {
		userInfo = "{\"auth\":1,\"status\":\"Active\",\"active_cons\":\"1\",\"max_connections\":\"1\"}";
		assertNotNull(new XtreamApi(account()).healthCheck().get(10, SECONDS));
	}

	@Test
	public void rejectsFailedAuthentication() {
		userInfo = "{\"auth\":0}";
		ExecutionException err = assertThrows(ExecutionException.class,
				() -> new XtreamApi(account()).healthCheck().get(10, SECONDS));
		assertTrue(err.getCause().getMessage().contains("authentication failed"));
	}

	/** Answers the account status request; every catalog or stream request gets HTTP 504. */
	private void serve(Socket s) throws IOException {
		BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), ISO_8859_1));
		String line = in.readLine();
		if (line == null) return;
		for (String h; (h = in.readLine()) != null && !h.isEmpty(); ) {
			// Skip headers.
		}
		String target = line.split(" ")[1];
		boolean status = target.contains("/player_api.php") && !target.contains("action=");
		byte[] body = status ? ("{\"user_info\":" + userInfo + "}").getBytes(UTF_8) : new byte[0];
		String head = "HTTP/1.1 " + (status ? "200 OK" : "504 Gateway Timeout") +
				"\r\nContent-Type: application/json\r\nContent-Length: " + body.length +
				"\r\nConnection: close\r\n\r\n";
		OutputStream out = s.getOutputStream();
		out.write(head.getBytes(ISO_8859_1));
		out.write(body);
		out.flush();
	}

	private XtreamAccount account() {
		return new XtreamAccount(0, "Test", 0, "127.0.0.1", server.getLocalPort(),
				"user", "pass", 0, null, 5);
	}
}

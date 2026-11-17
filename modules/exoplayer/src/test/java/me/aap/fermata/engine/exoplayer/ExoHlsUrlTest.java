package me.aap.fermata.engine.exoplayer;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** IPTV panels serve HLS from script URLs whose path does not end in .m3u8. */
public class ExoHlsUrlTest {
	@Test
	public void detectsHlsFromPathOrQuery() {
		assertTrue(ExoPlayerEngine.isHlsUrl("http://h/live/u/p/1.m3u8"));
		assertTrue(ExoPlayerEngine.isHlsUrl("http://h/play/live.php?mac=00&stream=1&extension=m3u8"));
		assertTrue(ExoPlayerEngine.isHlsUrl("http://h/get.php?username=u&output=M3U8"));
	}

	@Test
	public void ignoresOtherStreamsAndBadUrls() {
		assertFalse(ExoPlayerEngine.isHlsUrl("http://h/play/live.php?stream=1&extension=ts"));
		assertFalse(ExoPlayerEngine.isHlsUrl("http://h/movie/u/p/2.mkv?name=a.m3u8x"));
		assertFalse(ExoPlayerEngine.isHlsUrl("not a url"));
	}
}

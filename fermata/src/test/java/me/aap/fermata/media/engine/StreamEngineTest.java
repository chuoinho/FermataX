package me.aap.fermata.media.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;

import android.content.Context;
import android.net.Uri;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import me.aap.fermata.media.lib.MediaLib.ArchiveItem;
import me.aap.fermata.media.lib.MediaLib.PlayableItem;
import me.aap.fermata.media.lib.MediaLib.StreamItem;

@RunWith(RobolectricTestRunner.class)
public class StreamEngineTest {
	private static final long MINUTE = 60_000L;

	@Test
	public void finishedTimeshiftSpanContinuesFromCurrentPosition() throws Exception {
		FakeProvider provider = new FakeProvider();
		RecordingListener outer = new RecordingListener();
		StreamEngine engine = new StreamEngine(provider, outer);
		long now = System.currentTimeMillis();
		long start = now - 120 * MINUTE;
		shifted(engine, start, 30 * MINUTE, now - 20 * MINUTE);

		provider.listener.onEngineEnded(provider.engine);

		assertEquals(0, outer.endedCount);
		assertEquals(1, provider.prepared.size());
		long resumedAt = Long.parseLong(provider.prepared.get(0).getLocation().getQueryParameter("t"));
		assertEquals(start + 50 * MINUTE, resumedAt, 5_000L);
	}

	@Test
	public void timeshiftThatEndsAtOnceStopsInsteadOfLooping() throws Exception {
		FakeProvider provider = new FakeProvider();
		RecordingListener outer = new RecordingListener();
		StreamEngine engine = new StreamEngine(provider, outer);
		long now = System.currentTimeMillis();
		shifted(engine, now - 120 * MINUTE, 30 * MINUTE, now - 2_000L);

		provider.listener.onEngineEnded(provider.engine);

		assertEquals(1, outer.endedCount);
		assertEquals(0, provider.prepared.size());
	}

	@Test
	public void airingArchiveAsksOnlyForRecordedTimeAndThenContinues() throws Exception {
		FakeProvider provider = new FakeProvider();
		RecordingListener outer = new RecordingListener();
		StreamEngine engine = new StreamEngine(provider, outer);
		long now = System.currentTimeMillis();
		long start = now - 10 * MINUTE;
		// "Watch from beginning": the programme ends in 5 minutes; we are 5 minutes behind.
		set(engine, "source", archiveItem(start, now + 5 * MINUTE));
		set(engine, "state", 3);
		set(engine, "startTime", start);
		set(engine, "endTime", now + 5 * MINUTE);
		set(engine, "position", 2 * MINUTE);
		set(engine, "startStamp", now - 3 * MINUTE);

		provider.listener.onEngineEnded(provider.engine);

		assertEquals(0, outer.endedCount);
		assertEquals(1, provider.prepared.size());
		Uri u = provider.prepared.get(0).getLocation();
		assertEquals(start + 5 * MINUTE, Long.parseLong(u.getQueryParameter("t")), 5_000L);
		assertEquals(5 * MINUTE, Long.parseLong(u.getQueryParameter("d")), 5_000L);
	}

	@Test
	public void finishedArchiveEndsSoTheNextItemPlays() throws Exception {
		FakeProvider provider = new FakeProvider();
		RecordingListener outer = new RecordingListener();
		StreamEngine engine = new StreamEngine(provider, outer);
		long now = System.currentTimeMillis();
		long start = now - 60 * MINUTE;
		set(engine, "source", archiveItem(start, start + 30 * MINUTE));
		set(engine, "state", 3);
		set(engine, "startTime", start);
		set(engine, "endTime", start + 30 * MINUTE);
		set(engine, "position", 29 * MINUTE);
		set(engine, "startStamp", now - MINUTE + 3_000L);

		provider.listener.onEngineEnded(provider.engine);

		assertEquals(1, outer.endedCount);
		assertEquals(0, provider.prepared.size());
	}

	@Test
	public void minutePrecisionTimeshiftSkipsTheSecondsItCannotAskFor() throws Exception {
		FakeProvider provider = new FakeProvider();
		RecordingListener outer = new RecordingListener();
		StreamEngine engine = new StreamEngine(provider, outer);
		long now = System.currentTimeMillis();
		long start = now - now % MINUTE - 10 * MINUTE;
		// Xtream asks for whole minutes: resuming at 5:30 must ask for 5:00 and skip 30 s.
		set(engine, "source", archiveItem(streamItem(MINUTE), start, start + 20 * MINUTE));
		set(engine, "state", 3);
		set(engine, "startTime", start);
		set(engine, "endTime", start + 20 * MINUTE);
		set(engine, "position", 2 * MINUTE + 30_000L);
		set(engine, "startStamp", now - 3 * MINUTE);

		provider.listener.onEngineEnded(provider.engine);

		assertEquals(1, provider.prepared.size());
		PlayableItem i = provider.prepared.get(0);
		assertEquals(start + 5 * MINUTE, Long.parseLong(i.getLocation().getQueryParameter("t")));
		assertEquals(30_000L, i.getOffset(), 1_000L);
		long recorded = Math.min(start + 20 * MINUTE, System.currentTimeMillis()) - (start + 5 * MINUTE);
		assertEquals(recorded, Long.parseLong(i.getLocation().getQueryParameter("d")), 1_000L);
	}

	private static ArchiveItem archiveItem(long start, long end) {
		return archiveItem(streamItem(), start, end);
	}

	private static ArchiveItem archiveItem(StreamItem parent, long start, long end) {
		return (ArchiveItem) Proxy.newProxyInstance(ArchiveItem.class.getClassLoader(),
				new Class<?>[]{ArchiveItem.class}, (proxy, method, args) -> switch (method.getName()) {
					case "getParent" -> parent;
					case "getStartTime" -> start;
					case "getEndTime" -> end;
					case "isStream", "isSeekable" -> true;
					case "equals" -> proxy == args[0];
					case "hashCode" -> System.identityHashCode(proxy);
					case "toString" -> "TestArchiveItem";
					default -> defaultValue(method.getReturnType());
				});
	}

	/** Playing from {@code start + position}, started at {@code startStamp}. */
	private static void shifted(StreamEngine engine, long start, long position, long startStamp)
			throws Exception {
		set(engine, "source", streamItem());
		set(engine, "state", 3); // STATE_PLAYING
		set(engine, "startTime", start);
		set(engine, "endTime", start + 60 * MINUTE);
		set(engine, "position", position);
		set(engine, "startStamp", startStamp);
	}

	private static void set(Object target, String name, Object value) throws Exception {
		Field f = StreamEngine.class.getDeclaredField(name);
		f.setAccessible(true);
		f.set(target, value);
	}

	private static StreamItem streamItem() {
		return streamItem(1);
	}

	/** A stream whose timeshift URLs can start only at multiples of {@code precision} ms. */
	private static StreamItem streamItem(long precision) {
		return (StreamItem) Proxy.newProxyInstance(StreamItem.class.getClassLoader(),
				new Class<?>[]{StreamItem.class}, (proxy, method, args) -> switch (method.getName()) {
					case "getLocation" -> (args == null) ? Uri.parse("http://panel.test/live") :
							Uri.parse("http://panel.test/shift?t=" + args[0] + "&d=" + args[1]);
					case "getTimeShiftStart" -> (long) args[0] - (long) args[0] % precision;
					case "isSeekable" -> true;
					case "isStream", "isLiveStream" -> true;
					case "equals" -> proxy == args[0];
					case "hashCode" -> System.identityHashCode(proxy);
					case "toString" -> "TestStreamItem";
					default -> defaultValue(method.getReturnType());
				});
	}
	@Test
	public void forwardsInnerFirstFrameAsWrapperEngine() {
		FakeProvider provider = new FakeProvider();
		RecordingListener outer = new RecordingListener();
		StreamEngine wrapper = new StreamEngine(provider, outer);

		provider.emitFirstFrame();

		assertEquals(1, outer.firstFrameCount);
		assertSame(wrapper, outer.firstFrameEngine);
		assertNotSame(provider.engine, outer.firstFrameEngine);
	}

	@Test
	public void forwardsInnerAudioSessionChangesAsWrapperEngine() throws Exception {
		FakeProvider provider = new FakeProvider();
		RecordingListener outer = new RecordingListener();
		StreamEngine wrapper = new StreamEngine(provider, outer);

		provider.emitAudioSessionIdChanged(42);

		assertEquals(1, outer.audioSessionChangeCount);
		assertEquals(42, outer.audioSessionId);
		assertSame(wrapper, outer.audioSessionChangeEngine);
		assertNotSame(provider.engine, outer.audioSessionChangeEngine);
	}

	private static final class RecordingListener implements MediaEngine.Listener {
		private int firstFrameCount;
		private MediaEngine firstFrameEngine;
		private int audioSessionChangeCount;
		private int audioSessionId;
		private MediaEngine audioSessionChangeEngine;
		private int endedCount;

		@Override
		public void onEngineEnded(MediaEngine engine) {
			endedCount++;
		}

		@Override
		public void onVideoFirstFrame(MediaEngine engine) {
			firstFrameCount++;
			firstFrameEngine = engine;
		}

		public void onEngineAudioSessionIdChanged(MediaEngine engine, int audioSessionId) {
			audioSessionChangeCount++;
			audioSessionChangeEngine = engine;
			this.audioSessionId = audioSessionId;
		}
	}

	private static final class FakeProvider implements MediaEngineProvider {
		private final List<PlayableItem> prepared = new ArrayList<>();
		private final MediaEngine engine = (MediaEngine) Proxy.newProxyInstance(
				MediaEngine.class.getClassLoader(), new Class<?>[]{MediaEngine.class},
				(proxy, method, args) -> {
					if (method.getName().equals("prepare")) prepared.add((PlayableItem) args[0]);
					return defaultValue(method.getReturnType());
				});
		private MediaEngine.Listener listener;

		@Override
		public void init(Context context) {
		}

		@Override
		public MediaEngine createEngine(MediaEngine.Listener listener) {
			this.listener = listener;
			return engine;
		}

		private void emitFirstFrame() {
			listener.onVideoFirstFrame(engine);
		}

		private void emitAudioSessionIdChanged(int audioSessionId) throws Exception {
			Method callback = MediaEngine.Listener.class.getMethod(
					"onEngineAudioSessionIdChanged", MediaEngine.class, int.class);
			callback.invoke(listener, engine, audioSessionId);
		}
	}

	private static Object defaultValue(Class<?> type) {
		if (!type.isPrimitive() || (type == void.class)) return null;
		if (type == boolean.class) return false;
		if (type == char.class) return '\0';
		if (type == byte.class) return (byte) 0;
		if (type == short.class) return (short) 0;
		if (type == int.class) return 0;
		if (type == long.class) return 0L;
		if (type == float.class) return 0f;
		return 0d;
	}
}

package me.aap.fermata.addon.web.yt;

import android.content.Context;
import android.content.res.Resources;

import androidx.core.content.res.ResourcesCompat;

import me.aap.fermata.addon.web.R;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.log.Log;
import me.aap.utils.ui.UiUtils;
import me.aap.utils.ui.menu.OverlayMenu;
import me.aap.utils.ui.menu.OverlayMenuItem;

/**
 * YouTube player menu items inside FermataX's {@code ⋮} control menu: Subtitles (with
 * auto-translate), Audio Track, Loop video, Stable volume, and Sync test video.
 */
final class XfPlayerMenu {
	private static final int CC_OFF = -1;
	private static final int CC_TRANSLATE = -2;

	record Choice(boolean captions, int index) {
	}

	static void contributeMenu(YoutubeWebView web, OverlayMenu.Builder b,
			OverlayMenu.SelectionHandler handler, Context ctx, Resources r) {
		XfYoutubeSync s = web.xfSync;
		b.addItem(R.id.xf_subtitles,
				ResourcesCompat.getDrawable(r, me.aap.fermata.R.drawable.subtitles, ctx.getTheme()),
				r.getString(R.string.xf_subtitles)).setFutureSubmenu(
				menu -> populateCaptions(s, menu, handler, ctx));
		b.addItem(R.id.xf_audio_track,
				ResourcesCompat.getDrawable(r, me.aap.fermata.R.drawable.audiotrack, ctx.getTheme()),
				r.getString(R.string.xf_audio_track)).setFutureSubmenu(
				menu -> populateAudio(s, menu, handler));
		b.addItem(R.id.xf_loop, null, r.getString(R.string.xf_loop))
				.setChecked(s.loop(), false).setHandler(handler);
		if (s.hasStableVolume()) {
			b.addItem(R.id.xf_stable_volume, null, r.getString(R.string.xf_stable_volume))
					.setChecked(s.stableVolume(), false).setHandler(handler);
		}
		if (!"phone".equals(s.connection()) && web.getAddon().xfAvSyncEnabled()) {
			b.addItem(R.id.xf_sync_test, null, r.getString(R.string.xf_sync_test))
					.setChecked(s.syncTestOn(), false).setHandler(handler);
		}
		s.refreshPlayerState();
	}

	static boolean handleMenu(YoutubeWebView web, OverlayMenuItem item) {
		XfYoutubeSync s = web.xfSync;
		int id = item.getItemId();
		if (id == R.id.xf_loop) {
			s.setLoop(!s.loop());
			return true;
		} else if (id == R.id.xf_stable_volume) {
			s.setStableVolume(!s.stableVolume());
			return true;
		} else if (id == R.id.xf_sync_test) {
			s.setSyncTest(!s.syncTestOn());
			return true;
		}
		if (!(item.getData() instanceof Choice choice)) return false;
		if (choice.captions()) s.setCaptionTrack(choice.index());
		else s.setAudioTrack(choice.index());
		return true;
	}

	private static FutureSupplier<Void> populateCaptions(XfYoutubeSync sync, OverlayMenu.Builder menu,
			OverlayMenu.SelectionHandler handler, Context ctx) {
		menu.setSelectionHandler(handler);
		return sync.captionTracks().timeout(2500).main()
				.onFailure(err -> Log.e(err, "Failed to load caption tracks"))
				.map(list -> {
					String[] lines = split(list);
					if (lines.length == 0) {
						menu.addItem(UiUtils.getArrayItemId(0), null,
										ctx.getString(R.string.xf_subtitles_none))
								.setData(new Choice(true, CC_OFF));
						return null;
					}

					boolean any = false;
					for (String line : lines) any |= selected(line);
					menu.addItem(UiUtils.getArrayItemId(0), null, ctx.getString(R.string.xf_subtitles_off))
							.setChecked(!any, true).setData(new Choice(true, CC_OFF));

					int id = 0, translation = 0, track = 0;
					for (String line : lines) {
						if (!line.startsWith(">")) continue;
						menu.addItem(UiUtils.getArrayItemId(++id), null,
										ctx.getString(R.string.xf_subtitles_translate, label(line)))
								.setChecked(selected(line), true)
								.setData(new Choice(true, CC_TRANSLATE - translation++));
					}
					for (String line : lines) {
						if (line.startsWith(">")) continue;
						menu.addItem(UiUtils.getArrayItemId(++id), null, label(line))
								.setChecked(selected(line), true).setData(new Choice(true, track++));
					}
					return null;
				});
	}

	private static FutureSupplier<Void> populateAudio(XfYoutubeSync sync, OverlayMenu.Builder menu,
			OverlayMenu.SelectionHandler handler) {
		menu.setSelectionHandler(handler);
		return sync.audioTracks().timeout(2500).main()
				.onFailure(err -> Log.e(err, "Failed to load audio tracks"))
				.map(list -> {
					String[] lines = split(list);
					if (lines.length == 0) {
						menu.addItem(me.aap.fermata.R.id.auto, null, me.aap.fermata.R.string.auto)
								.setChecked(true, true);
						return null;
					}
					for (int i = 0; i < lines.length; i++) {
						menu.addItem(UiUtils.getArrayItemId(i), null, label(lines[i]))
								.setChecked(selected(lines[i]), true).setData(new Choice(false, i));
					}
					return null;
				});
	}

	private static String[] split(String list) {
		return ((list == null) || list.isEmpty()) ? new String[0] : list.split("\n");
	}

	private static boolean selected(String line) {
		int at = line.startsWith(">") ? 1 : 0;
		return (line.length() > at) && (line.charAt(at) == '*');
	}

	private static String label(String line) {
		int from = line.startsWith(">") ? 2 : 1;
		return (line.length() > from) ? line.substring(from) : "?";
	}

	private XfPlayerMenu() {
	}
}

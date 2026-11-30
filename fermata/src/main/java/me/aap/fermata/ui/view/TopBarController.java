package me.aap.fermata.ui.view;

import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import me.aap.fermata.media.lib.MediaLib.PlayableItem;
import me.aap.fermata.media.service.PlaybackSnapshot;
import me.aap.fermata.ui.activity.MainActivityDelegate;
import me.aap.fermata.ui.policy.ItemRoutePolicy;
import me.aap.fermata.ui.policy.PhoneRootPolicy;
import me.aap.fermata.ui.policy.TopBarPolicy;
import me.aap.fermata.ui.policy.TopBarPolicy.State;
import me.aap.utils.ui.UiUtils;
import me.aap.utils.ui.fragment.ActivityFragment;
import me.aap.utils.ui.view.ToolBarView;

/**
 * Single Fermata authority for common top-bar state.
 *
 * <p>Fragment/tool mediators may contribute actions and geometry, but Back visibility and the
 * canonical title are resolved and rendered here for every runtime host.</p>
 */
public final class TopBarController {
	private TopBarController() {
	}

	public static void refresh(MainActivityDelegate activity) {
		refresh(activity, activity.getActiveFragment());
	}

	public static void refresh(MainActivityDelegate activity,
			@Nullable ActivityFragment fragment) {
		if ((fragment == null) || (fragment.getContext() == null)) return;
		ToolBarView toolBar = activity.getToolBar();
		if (toolBar == null) return;
		if (!applyVisibility(toolBar, fragment)) return;

		State state = resolveState(activity, fragment);
		View back = toolBar.findViewById(me.aap.utils.R.id.tool_bar_back_button);
		if ((back != null) && (back.getVisibility() != state.backVisibility()))
			back.setVisibility(state.backVisibility());
		TextView title = toolBar.findViewById(me.aap.utils.R.id.tool_bar_title);
		if ((title != null) && !TextUtils.equals(title.getText(), state.title()))
			title.setText(state.title());
		if (title != null) {
			// Root pages hide Back, which would leave the title flush against the screen edge.
			int start = (state.backVisibility() == View.GONE) ? UiUtils.toIntPx(title.getContext(), 14) : 0;
			if (title.getPaddingStart() != start) title.setPaddingRelative(start, title.getPaddingTop(),
					title.getPaddingEnd(), title.getPaddingBottom());
		}
		if (toolBar instanceof FermataToolBarView ftb) {
			ftb.applyGlassThemeIfNeeded();
		}
	}

	/** Applies the fragment-wide chrome rule after a mediator restores its own visibility. */
	public static boolean applyVisibility(ToolBarView toolBar, ActivityFragment fragment) {
		MainActivityDelegate activity = MainActivityDelegate.get(toolBar.getContext());
		boolean carHidden = activity.isCarActivity() &&
				(fragment instanceof me.aap.fermata.xf.XfNavigable n) && n.xfFullScreen();
		int visibility = carHidden ? View.GONE : TopBarPolicy.resolveTopBarVisibility(
				fragment.getFragmentId(), activity.isBarsHidden());
		if (toolBar.getVisibility() != visibility) toolBar.setVisibility(visibility);
		return visibility == View.VISIBLE;
	}

	@NonNull
	public static State resolveState(MainActivityDelegate activity, ActivityFragment fragment) {
		PlaybackSnapshot snapshot = activity.getMediaSessionCallback().getPlaybackSnapshot();
		PlayableItem item = snapshot.getItem();
		int playbackOwnerFragmentId = (item == null) ? 0 :
				ItemRoutePolicy.getPlaybackOwnerFragmentId(item);
		if ((fragment instanceof TopBarPlaybackContext context) &&
				!context.usePlaybackTitle(snapshot)) playbackOwnerFragmentId = 0;
		boolean isPrimaryRoot = PhoneRootPolicy.isPrimaryRoot(activity.getRuntimeHostMode(),
				activity.getPhoneRootId(), fragment.getFragmentId()) && fragment.isRootPage();
		return TopBarPolicy.resolve(activity.getRuntimeHostMode(),
				isPrimaryRoot,
				fragment.getFragmentId(),
				playbackOwnerFragmentId, fragment.getTitle(), snapshot.getDisplayTitle(),
				snapshot.getPreparationStatus());
	}
}

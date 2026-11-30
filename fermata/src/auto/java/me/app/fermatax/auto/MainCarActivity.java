package me.app.fermatax.auto;

import static android.view.KeyEvent.KEYCODE_BACK;
import static android.view.KeyEvent.KEYCODE_DPAD_CENTER;
import static android.view.KeyEvent.KEYCODE_DPAD_DOWN;
import static android.view.KeyEvent.KEYCODE_DPAD_DOWN_LEFT;
import static android.view.KeyEvent.KEYCODE_DPAD_DOWN_RIGHT;
import static android.view.KeyEvent.KEYCODE_DPAD_LEFT;
import static android.view.KeyEvent.KEYCODE_DPAD_RIGHT;
import static android.view.KeyEvent.KEYCODE_DPAD_UP;
import static android.view.KeyEvent.KEYCODE_DPAD_UP_LEFT;
import static android.view.KeyEvent.KEYCODE_DPAD_UP_RIGHT;
import static me.aap.utils.async.Completed.completed;
import static me.aap.utils.async.Completed.failed;
import static me.aap.utils.ui.UiUtils.showAlert;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.TextView.OnEditorActionListener;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.fragment.app.FragmentManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.apps.auto.sdk.CarActivity;
import com.google.android.apps.auto.sdk.CarUiController;
import com.google.android.gms.car.CarActivityHost;

import java.lang.reflect.Field;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;

import me.aap.fermata.FermataApplication;
import me.aap.fermata.R;
import me.aap.fermata.addon.AddonInfo;
import me.aap.fermata.addon.AddonManager;
import me.aap.fermata.addon.AddonState;
import me.aap.fermata.auto.AutomotiveConnectionState;
import me.aap.fermata.auto.AutomotiveNavigationController;
import me.aap.fermata.auto.AutomotiveNavigationController.OpenResult;
import me.aap.fermata.auto.OpenOnCarKind;
import me.aap.fermata.auto.OpenOnCarRequest;
import me.aap.fermata.auto.OpenOnCarRequestHandler;
import me.aap.fermata.media.service.FermataMediaService;
import me.aap.fermata.media.service.FermataMediaServiceConnection;
import me.aap.fermata.ui.activity.FermataActivity;
import me.aap.fermata.ui.activity.MainActivityDelegate;
import me.aap.fermata.ui.activity.AsyncOperationController.DiagnosticsObserver;
import me.aap.fermata.ui.view.MediaItemListView;
import me.aap.fermata.ui.view.VideoView;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.async.Promise;
import me.aap.utils.function.Cancellable;
import me.aap.utils.function.Function;
import me.aap.utils.function.Supplier;
import me.aap.utils.log.Log;
import me.aap.utils.ui.activity.ActivityDelegate;
import me.aap.utils.ui.fragment.ActivityFragment;
import me.aap.utils.ui.menu.OverlayMenu;
import me.aap.utils.ui.view.TextChangedListener;

/**
 * @author Andrey Pavlenko
 */
public class MainCarActivity extends CarActivity implements FermataActivity {
	private static final DirectAppStartupCoordinator<FermataMediaServiceConnection> STARTUP =
			new DirectAppStartupCoordinator<>(FermataMediaServiceConnection::isConnected,
					FermataMediaServiceConnection::disconnect);
	private static MainCarActivity currentInstance;

	public static MainCarActivity getActiveInstance() {
		return currentInstance;
	}
	@SuppressWarnings("unchecked")
	@NonNull
	private FutureSupplier<MainActivityDelegate> delegate =
			(FutureSupplier<MainActivityDelegate>) NO_DELEGATE;
	private CarEditText editText;
	private EditText activeInput;
	private TextWatcher textWatcher;
	private boolean ownsEditorActionListener;
	private CarKeyboardOverlay keyboardOverlay;
	private CarTextInputSession textInputSession;
	private long inputGeneration;
	private Promise<MainActivityDelegate> delegatePromise;
	private MainActivityDelegate createdDelegate;
	private Function<Context, ActivityDelegate> contextDelegate;
	private long startupGeneration;
	private boolean resumed;
	private boolean delegateResumed;
	private boolean destroyed;
	private boolean finishRequested;
	private boolean finishing;
	private CarActivityHost carActivityHost;
	private final long diagnosticsActivityId = DiagnosticsObserver.nextId();
	private final ProjectedBackEventFilter projectedBackEventFilter =
			new ProjectedBackEventFilter();
	private final AutomotiveNavigationController.Navigator phoneNavigator =
			new AutomotiveNavigationController.Navigator() {
				@Override
				public FutureSupplier<OpenResult> open(int destinationId,
						BooleanSupplier stillCurrent) {
					return openFromPhone(destinationId, stillCurrent);
				}

				@Override
				public FutureSupplier<OpenResult> open(OpenOnCarRequest request,
						BooleanSupplier stillCurrent) {
					return openFromPhone(request, stillCurrent);
				}
			};
	private final Object controlVisibilityOwner = new Object();

	@NonNull
	@Override
	public FutureSupplier<MainActivityDelegate> getActivityDelegate() {
		return delegate;
	}

	@Override
	public boolean isDestroyed() {
		return destroyed;
	}

	@Override
	public void attach(CarActivityHost host) {
		super.attach(host);
		this.carActivityHost = host;
	}

	CarActivityHost getCarActivityHost() {
		if (carActivityHost != null) return carActivityHost;
		try {
			for (Class<?> clz = getClass(); clz != null; clz = clz.getSuperclass()) {
				for (Field f : clz.getDeclaredFields()) {
					if (CarActivityHost.class.isAssignableFrom(f.getType())) {
						f.setAccessible(true);
						Object val = f.get(this);
						if (val instanceof CarActivityHost) {
							carActivityHost = (CarActivityHost) val;
							return carActivityHost;
						}
					}
				}
			}
		} catch (Throwable t) {
			Log.w(t, "Failed to resolve CarActivityHost via reflection");
		}
		return null;
	}

	@Override
	protected void attachBaseContext(Context base) {
		super.attachBaseContext(MainActivityDelegate.attachBaseContext(base));
	}

	private android.view.LayoutInflater xfHostInflater;
	private android.view.LayoutInflater xfCarInflater;

	@Override
	public android.view.LayoutInflater getLayoutInflater() {
		android.view.LayoutInflater host = super.getLayoutInflater();
		if (host == null) return null;
		if (host == xfHostInflater) return xfCarInflater;
		android.view.LayoutInflater car = me.aap.fermata.xf.XfCarContext.inflater(host, this);
		if (car != host) {
			xfHostInflater = host;
			xfCarInflater = car;
		}
		return car;
	}

	@Override
	public void onCreate(Bundle savedInstanceState) {
		currentInstance = this;
		MainActivityDelegate.setTheme(this, true);
		super.onCreate(savedInstanceState);
		initCarActivity(this);
		// CarActivity creation is an authoritative projected-host signal. Open the new generation
		// synchronously so the media-service bind cannot race the asynchronous CarConnection value.
		CarSessionCoordinator.sessionStarted();
		int notifColor = FermataMediaServiceConnection.resolveNotificationColor(this);
		DirectAppStartupCoordinator.Startup<FermataMediaServiceConnection> startup =
				STARTUP.begin(() -> FermataMediaServiceConnection.connect(notifColor));
		startupGeneration = startup.getGeneration();
		DiagnosticsObserver.activity(DiagnosticsObserver.ActivityEvent.CREATED, diagnosticsActivityId);
		Promise<MainActivityDelegate> promise = delegatePromise = new Promise<>();
		delegate = promise;
		startup.getConnection().main().onCompletion((connection, failure) ->
				completeStartup(savedInstanceState, startupGeneration, promise, connection, failure));
	}

	static void initCarActivity(CarActivity a) {
		a.setIgnoreConfigChanges(0xFFFFFFFF);
		CarUiController ctrl = a.getCarUiController();
		ctrl.getStatusBarController().hideAppHeader();
		ctrl.getMenuController().hideMenuButton();
	}

	private void completeStartup(Bundle state, long generation, Promise<MainActivityDelegate> promise,
			FermataMediaServiceConnection connection, Throwable failure) {
		if (failure != null) {
			DiagnosticsObserver.startupDetail(DiagnosticsObserver.StartupEvent.UI_FAILED,
					generation, 0L, 0);
			STARTUP.uiFailed(generation);
			if (!destroyed && STARTUP.isCurrent(generation)) {
				showAlert(getContext(), String.valueOf(failure));
			}
			promise.completeExceptionally(failure);
			return;
		}
		if (destroyed || !STARTUP.beginUi(generation, connection)) {
			DiagnosticsObserver.startupDetail(DiagnosticsObserver.StartupEvent.UI_FAILED,
					generation, 0L, 0);
			promise.cancel();
			return;
		}

		MainActivityDelegate d = null;
		try {
			MainActivityDelegate created =
					new MainActivityDelegate(this, connection.createBinder());
			d = created;
			createdDelegate = created;
			contextDelegate = ctx -> created;
			ActivityDelegate.setContextToDelegate(contextDelegate);
			// Views can synchronously resolve the delegate while onActivityCreate inflates the layout.
			delegate = completed(created);
			created.onActivityCreate(state);
			if (resumed) resumeDelegate(created);
			if (finishRequested) created.onActivityFinish();
			STARTUP.uiReady(generation);
			promise.complete(created);
		} catch (Throwable error) {
			DiagnosticsObserver.startupDetail(DiagnosticsObserver.StartupEvent.UI_FAILED,
					generation, 0L, 0);
			Log.e(error, "Direct AA startup failed while attaching UI");
			if (d != null) {
				try {
					d.onActivityDestroy();
				} catch (Throwable cleanupError) {
					Log.e(cleanupError, "Failed to clean up incomplete AA startup");
				}
			}
			createdDelegate = null;
			delegateResumed = false;
			clearOwnedContextDelegate();
			delegate = (FutureSupplier<MainActivityDelegate>) NO_DELEGATE;
			STARTUP.uiFailed(generation);
			promise.completeExceptionally(error);
			if (!destroyed && STARTUP.isCurrent(generation)) {
				showAlert(getContext(), String.valueOf(error));
			}
		}
	}

	@Override
	public void onResume() {
		super.onResume();
		AutomotiveConnectionState.get().appVisibilityChanged(controlVisibilityOwner, true);
		AutomotiveNavigationController.get().register(phoneNavigator);
		DiagnosticsObserver.activity(DiagnosticsObserver.ActivityEvent.RESUMED, diagnosticsActivityId);
		resumed = true;
		MainActivityDelegate d = createdDelegate;
		if (d != null) {
			resumeDelegate(d);
			d.getMediaSessionCallback().getVideoOutputCoordinator().reconcile();
		}
	}

	@Override
	public void onStart() {
		me.aap.fermata.xf.XfKeepDrawing.start(getContext());
		super.onStart();
		MainActivityDelegate d = createdDelegate;
		if (d != null) d.onHostForegrounded();
	}

	@Override
	public void onNewIntent(Intent intent) {
		super.onNewIntent(intent);
		setIntent(intent);
		MainActivityDelegate d = createdDelegate;
		if (d != null) d.onHostNewIntent(intent);
	}

	@Override
	public void onPause() {
		stopInput();
		// Preserve the playback host lease while Maps covers us; unregister only on destroy.
		AutomotiveNavigationController.get().suspend(phoneNavigator);
		AutomotiveConnectionState.get().appVisibilityChanged(controlVisibilityOwner, false);
		super.onPause();
		DiagnosticsObserver.activity(DiagnosticsObserver.ActivityEvent.PAUSED, diagnosticsActivityId);
		resumed = false;
		MainActivityDelegate d = createdDelegate;
		if ((d == null) || !delegateResumed) return;
		delegateResumed = false;
		d.onActivityPause();
	}

	@Override
	@SuppressWarnings("unchecked")
	public void onDestroy() {
		stopInput();
		AutomotiveNavigationController.get().unregister(phoneNavigator);
		AutomotiveConnectionState.get().appVisibilityChanged(controlVisibilityOwner, false);
		destroyed = true;
		if (currentInstance == this) {
			currentInstance = null;
			me.aap.fermata.xf.XfKeepDrawing.stop(getContext());
		}
		DiagnosticsObserver.activity(DiagnosticsObserver.ActivityEvent.DESTROYED, diagnosticsActivityId);
		super.onDestroy();
		MainActivityDelegate d = createdDelegate;
		createdDelegate = null;
		delegateResumed = false;
		if (d != null) d.onActivityDestroy();
		STARTUP.activityDestroyed(startupGeneration);
		clearOwnedContextDelegate();
		Promise<MainActivityDelegate> promise = delegatePromise;
		delegatePromise = null;
		if ((promise != null) && !promise.isDone()) promise.cancel();
		delegate = (FutureSupplier<MainActivityDelegate>) NO_DELEGATE;
	}

	private void resumeDelegate(MainActivityDelegate d) {
		if (delegateResumed) return;
		delegateResumed = true;
		d.onActivityResume();
	}

	private void clearOwnedContextDelegate() {
		Function<Context, ActivityDelegate> owner = contextDelegate;
		contextDelegate = null;
		if ((owner != null) && (ActivityDelegate.getContextToDelegate() == owner)) {
			ActivityDelegate.setContextToDelegate(null);
		}
	}

	@Override
	public void onConfigurationChanged(Configuration configuration) {
		Log.i("Configuration changed: ", configuration);
		super.onConfigurationChanged(configuration);
	}

	@Override
	@SuppressWarnings("unchecked")
	public View findViewById(int i) {
		return super.findViewById(i);
	}

	@NonNull
	@Override
	public FragmentManager getSupportFragmentManager() {
		return super.getSupportFragmentManager();
	}

	@Override
	public View getCurrentFocus() {
		return null;
	}

	public boolean isCarActivity() {
		return true;
	}

	@Override
	public void setRequestedOrientation(int requestedOrientation) {
	}

	public void recreate() {
	}

	public void finish() {
		if (Looper.myLooper() != Looper.getMainLooper()) {
			FermataApplication.get().getHandler().post(this::finish);
			return;
		}
		if (finishing) return;
		finishing = true;
		finishRequested = true;

		MainActivityDelegate d = createdDelegate;
		if (d != null) {
			try {
				if (d.getMediaServiceBinder() != null) {
					var cb = d.getMediaServiceBinder().getMediaSessionCallback();
					if (cb != null) cb.onStop();
				}
			} catch (Throwable t) {
				Log.w(t, "Failed to stop media callback on finish");
			}
			try {
				FermataMediaService.suspendActiveInstanceForAutomotiveDisconnect();
			} catch (Throwable t) {
				Log.w(t, "Failed to suspend media on finish");
			}
			d.onActivityFinish();
		}

		CarSessionCoordinator.shutdown(this);

		FermataMediaServiceConnection connection = takeServiceForShutdown();
		if (connection != null) connection.disconnect();

		CarActivityHost host = getCarActivityHost();
		if (host != null) {
			try {
				host.finish();
			} catch (Throwable t) {
				Log.e(t, "Failed to finish CarActivityHost");
			}
		}
	}

	static FermataMediaServiceConnection takeServiceForShutdown() {
		return STARTUP.shutdown();
	}

	static void finishForAutoDisconnect() {
		MainCarActivity activity = currentInstance;
		if (activity == null) return;
		FermataApplication.get().getHandler().post(activity::finish);
	}

	private FutureSupplier<OpenResult> openFromPhone(int destinationId,
			BooleanSupplier stillCurrent) {
		MainActivityDelegate delegate = createdDelegate;
		if (!stillCurrent.getAsBoolean()) return completed(OpenResult.CANCELLED);
		if (!resumed || destroyed || (delegate == null)) return completed(OpenResult.NOT_READY);
		Promise<OpenResult> result = new Promise<>();
		FermataApplication.get().getHandler().post(() -> {
			if (!stillCurrent.getAsBoolean() || !resumed || destroyed ||
					(createdDelegate != delegate)) {
				result.complete(OpenResult.CANCELLED);
				return;
			}
			delegate.showFragmentWhenReadyGuarded(destinationId, null, () ->
					stillCurrent.getAsBoolean() && resumed && !destroyed &&
							(createdDelegate == delegate)).onCompletion((opened, error) -> {
				if (!stillCurrent.getAsBoolean() || !resumed || destroyed ||
						(createdDelegate != delegate)) result.complete(OpenResult.CANCELLED);
				else if (error != null) result.complete(OpenResult.FAILED);
				else if (Boolean.TRUE.equals(opened)) result.complete(OpenResult.OPENED);
				else result.complete(failedOpenResult(destinationId));
			});
		});
		return result;
	}

	private FutureSupplier<OpenResult> openFromPhone(OpenOnCarRequest request,
			BooleanSupplier stillCurrent) {
		return dispatchPhoneRequest(request, stillCurrent,
				destinationId -> openFromPhone(destinationId, stillCurrent),
				typed -> openWebFromPhone(typed, stillCurrent),
				typed -> openMediaFromPhone(typed, stillCurrent),
				typed -> openStremioFromPhone(typed, stillCurrent));
	}

	private FutureSupplier<OpenResult> openStremioFromPhone(OpenOnCarRequest request,
			BooleanSupplier stillCurrent) {
		MainActivityDelegate captured = createdDelegate;
		if (!stillCurrent.getAsBoolean()) return completed(OpenResult.CANCELLED);
		if (!resumed || destroyed || (captured == null)) return completed(OpenResult.NOT_READY);
		BooleanSupplier guard = () -> stillCurrent.getAsBoolean() && resumed && !destroyed &&
				(createdDelegate == captured);
		Promise<OpenResult> result = new Promise<>();
		FermataApplication.get().getHandler().post(() -> {
			if (!guard.getAsBoolean()) { result.complete(OpenResult.CANCELLED); return; }
			AddonManager manager = AddonManager.get();
			AddonInfo info = manager.getAddonInfo(R.id.stremio_fragment);
			if ((info == null) || (manager.getAddonState(info) != AddonState.LOADED)) {
				result.complete(OpenResult.NOT_READY); return;
			}
			captured.showFragmentWhenReadyGuarded(R.id.stremio_fragment, null, guard)
					.onCompletion((opened, error) -> captured.post(() -> {
				if (!guard.getAsBoolean()) result.complete(OpenResult.CANCELLED);
				else if (error != null) result.complete(OpenResult.FAILED);
				else if (!Boolean.TRUE.equals(opened)) result.complete(OpenResult.NOT_READY);
				else {
					ActivityFragment fragment = captured.getActiveFragment();
					if ((fragment == null) || (fragment.getFragmentId() != R.id.stremio_fragment) ||
							!(fragment instanceof OpenOnCarRequestHandler handler))
						result.complete(OpenResult.NOT_READY);
					else result.complete(handler.openOnCar(request, guard));
				}
			}));
		});
		return result;
	}

	private FutureSupplier<OpenResult> openMediaFromPhone(OpenOnCarRequest request,
			BooleanSupplier stillCurrent) {
		MainActivityDelegate captured = createdDelegate;
		if (!stillCurrent.getAsBoolean()) return completed(OpenResult.CANCELLED);
		if (!resumed || destroyed || captured == null) return completed(OpenResult.NOT_READY);
		BooleanSupplier guard = () -> stillCurrent.getAsBoolean() && resumed && !destroyed &&
				createdDelegate == captured;
		Promise<OpenResult> result = new Promise<>();
		captured.post(() -> {
			if (!guard.getAsBoolean()) { result.complete(OpenResult.CANCELLED); return; }
			if (hasCustomEngineProvider(captured)) {
				result.complete(OpenResult.NOT_READY); return;
			}
			if (request.kind() == OpenOnCarKind.YOUTUBE_VIDEO) {
				captured.showFragmentWhenReadyGuarded(R.id.youtube_fragment, null, guard)
						.onCompletion((opened, error) -> captured.post(() -> {
					if (!guard.getAsBoolean()) result.complete(OpenResult.CANCELLED);
					else if (error != null) result.complete(OpenResult.FAILED);
					else if (hasCustomEngineProvider(captured)) result.complete(OpenResult.NOT_READY);
					else if (!Boolean.TRUE.equals(opened) ||
							!(captured.getActiveFragment() instanceof OpenOnCarRequestHandler handler))
						result.complete(OpenResult.NOT_READY);
					else result.complete(handler.openOnCar(request, guard));
				}));
				return;
			}
			var media = (me.aap.fermata.auto.OpenOnCarMediaRouting.MediaItem) request.payload();
			int destination = me.aap.fermata.ui.policy.ItemRoutePolicy.getFragmentId(media.item());
			if (destination == 0) { result.complete(OpenResult.NOT_READY); return; }
			captured.showFragmentWhenReadyGuarded(destination, null, guard).onCompletion((opened, error) ->
					captured.post(() -> {
				if (!guard.getAsBoolean()) result.complete(OpenResult.CANCELLED);
				else if (error != null) result.complete(OpenResult.FAILED);
				else if (!Boolean.TRUE.equals(opened)) result.complete(OpenResult.NOT_READY);
				else if (hasCustomEngineProvider(captured)) result.complete(OpenResult.NOT_READY);
				else captured.getBody().playRoutedItem(media.item(), media.position(),
						new me.aap.fermata.auto.OpenOnCarMediaRouting.Admission(
								me.aap.fermata.ui.policy.RuntimeHostMode.AA_PROJECTION, guard))
						.onCompletion((value, failure) -> result.complete(failure == null ? value : OpenResult.FAILED));
			}));
		});
		return result;
	}

	/** Must run after readiness callbacks: Cast/custom providers can activate while waiting. */
	private static boolean hasCustomEngineProvider(MainActivityDelegate delegate) {
		return delegate.getMediaSessionCallback().hasCustomEngineProvider();
	}

	static FutureSupplier<OpenResult> dispatchPhoneRequest(OpenOnCarRequest request,
			BooleanSupplier stillCurrent, IntFunction<FutureSupplier<OpenResult>> openAddon,
			java.util.function.Function<OpenOnCarRequest, FutureSupplier<OpenResult>> openWeb,
			java.util.function.Function<OpenOnCarRequest, FutureSupplier<OpenResult>> openMedia) {
		return dispatchPhoneRequest(request, stillCurrent, openAddon, openWeb, openMedia,
				typed -> completed(OpenResult.NOT_READY));
	}

	static FutureSupplier<OpenResult> dispatchPhoneRequest(OpenOnCarRequest request,
			BooleanSupplier stillCurrent, IntFunction<FutureSupplier<OpenResult>> openAddon,
			java.util.function.Function<OpenOnCarRequest, FutureSupplier<OpenResult>> openWeb,
			java.util.function.Function<OpenOnCarRequest, FutureSupplier<OpenResult>> openMedia,
			java.util.function.Function<OpenOnCarRequest, FutureSupplier<OpenResult>> openStremio) {
		if (!stillCurrent.getAsBoolean()) return completed(OpenResult.CANCELLED);
		if ((request.kind() == OpenOnCarKind.STREMIO_PLAYER) &&
				(request.addonId() == R.id.stremio_fragment) && (request.payload() instanceof String))
			return openStremio.apply(request);
		if ((request.kind() == OpenOnCarKind.MEDIA_ITEM &&
				request.payload() instanceof me.aap.fermata.auto.OpenOnCarMediaRouting.MediaItem) ||
				(request.kind() == OpenOnCarKind.YOUTUBE_VIDEO && request.addonId() == R.id.youtube_fragment))
			return openMedia.apply(request);
		return dispatchPhoneRequest(request, stillCurrent, openAddon, openWeb);
	}

	private FutureSupplier<OpenResult> openWebFromPhone(OpenOnCarRequest request,
			BooleanSupplier stillCurrent) {
		MainActivityDelegate captured = createdDelegate;
		if (!stillCurrent.getAsBoolean()) return completed(OpenResult.CANCELLED);
		if (!resumed || destroyed || (captured == null)) return completed(OpenResult.NOT_READY);
		BooleanSupplier guard = () -> stillCurrent.getAsBoolean() && resumed && !destroyed &&
				(createdDelegate == captured);
		Promise<OpenResult> result = new Promise<>();
		FermataApplication.get().getHandler().post(() -> {
			if (!guard.getAsBoolean()) { result.complete(OpenResult.CANCELLED); return; }
			int targetFragmentId = request.addonId() != 0 ? request.addonId() : R.id.web_browser_fragment;
			AddonManager manager = AddonManager.get();
			AddonInfo info = manager.getAddonInfo(targetFragmentId);
			// Source synchronization cannot install a module on the car.
			if ((info == null) || (manager.getAddonState(info) != AddonState.LOADED)) {
				result.complete(OpenResult.NOT_READY); return;
			}
			captured.showFragmentWhenReadyGuarded(targetFragmentId, null, guard)
					.onCompletion((opened, error) -> captured.post(() -> {
				if (!guard.getAsBoolean()) result.complete(OpenResult.CANCELLED);
				else if (error != null) result.complete(OpenResult.FAILED);
				else if (!Boolean.TRUE.equals(opened)) result.complete(OpenResult.NOT_READY);
				else {
					ActivityFragment fragment = captured.getActiveFragment();
					if ((fragment == null) || (fragment.getFragmentId() != targetFragmentId) ||
							!(fragment instanceof OpenOnCarRequestHandler handler))
						result.complete(OpenResult.NOT_READY);
					else result.complete(handler.openOnCar(request, guard));
				}
			}));
		});
		return result;
	}

	static FutureSupplier<OpenResult> dispatchPhoneRequest(OpenOnCarRequest request,
			BooleanSupplier stillCurrent, IntFunction<FutureSupplier<OpenResult>> openAddon,
			java.util.function.Function<OpenOnCarRequest, FutureSupplier<OpenResult>> openWeb) {
		if (!stillCurrent.getAsBoolean()) return completed(OpenResult.CANCELLED);
		if ((request.kind() == OpenOnCarKind.WEB_URL) &&
				(request.addonId() == R.id.web_browser_fragment || request.addonId() == R.id.tiktok_fragment) && (request.payload() instanceof String))
			return openWeb.apply(request);
		return dispatchPhoneRequest(request, stillCurrent, openAddon);
	}

	static FutureSupplier<OpenResult> dispatchPhoneRequest(OpenOnCarRequest request,
			BooleanSupplier stillCurrent, IntFunction<FutureSupplier<OpenResult>> openAddon) {
		if (!stillCurrent.getAsBoolean()) return completed(OpenResult.CANCELLED);
		// Compatibility path for addon-only callers: never pass a typed payload to setInput.
		if (request.kind() != OpenOnCarKind.OPEN_ADDON) return completed(OpenResult.NOT_READY);
		return openAddon.apply(request.addonId());
	}

	private static OpenResult failedOpenResult(int destinationId) {
		AddonInfo info = AddonManager.get().getAddonInfo(destinationId);
		if (info == null) return OpenResult.FAILED;
		return switch (AddonManager.get().getAddonState(info)) {
			case DISABLED -> OpenResult.DISABLED;
			case FAILED -> OpenResult.FAILED;
			default -> OpenResult.NOT_READY;
		};
	}

	@Override
	public FutureSupplier<Intent> startActivityForResult(Supplier<Intent> intent) {
		return failed(new UnsupportedOperationException());
	}

	public FutureSupplier<int[]> checkPermissions(String... perms) {
		return failed(new UnsupportedOperationException());
	}

	@Override
	public Window getWindow() {
		return c();
	}

	@Override
	public EditText startInput(TextWatcher w) {
		cancelTextInputSession();
		inputGeneration++;
		if (editText == null) editText = new CarEditText(this);
		setActiveInput(editText, w);
		if (w instanceof OnEditorActionListener listener)
			editText.setOnEditorActionListener(listener);
		startCarInput(editText, false);
		return editText;
	}

	@Override
	public EditText startInput(EditText target, boolean submitOnEnter, TextWatcher w) {
		cancelTextInputSession();
		if (!(target instanceof CarEditText input)) {
			return startInput(w);
		}
		inputGeneration++;
		setActiveInput(input, w);
		startCarInput(input, submitOnEnter);
		return input;
	}

	boolean isVoiceInputEnabled() {
		MainActivityDelegate delegate = createdDelegate;
		return (delegate != null) && delegate.getPrefs().getVoiceControlEnabledPref();
	}

	void requestVoiceInput(EditText input) {
		if ((input == null) || (input != activeInput)) return;
		long generation = inputGeneration;
		getActivityDelegate().onSuccess(activity ->
				activity.startSpeechRecognizer(null, true).onSuccess(results ->
						getWindow().getDecorView().post(() -> {
							if ((generation != inputGeneration) || (input != activeInput) ||
									(results == null) || results.isEmpty()) return;
							input.setText(results.get(0));
							input.setSelection(input.getText().length());
							if (keyboardOverlay != null) keyboardOverlay.refreshValue();
						})));
	}

	private void setActiveInput(EditText input, TextWatcher w) {
		if ((activeInput != null) && (textWatcher != null)) {
			activeInput.removeTextChangedListener(textWatcher);
		}
		if ((activeInput != null) && ownsEditorActionListener)
			activeInput.setOnEditorActionListener(null);

		activeInput = input;
		textWatcher = w;
		ownsEditorActionListener = true;
		input.setOnEditorActionListener(null);
		input.addTextChangedListener(w);
	}

	private void setActiveEmbeddedInput(EditText input) {
		if ((activeInput != null) && (textWatcher != null))
			activeInput.removeTextChangedListener(textWatcher);
		if ((activeInput != null) && ownsEditorActionListener)
			activeInput.setOnEditorActionListener(null);
		activeInput = input;
		textWatcher = null;
		ownsEditorActionListener = false;
	}

	private void startCarInput(CarEditText input, boolean submitOnEnter) {
		getWindow().getDecorView().post(() -> {
			if (input != activeInput) return;
			input.requestFocus();
			showKeyboardOverlay(input, submitOnEnter);
		});
	}

	private void showKeyboardOverlay(EditText input, boolean submitOnEnter) {
		getKeyboardOverlay().show(input, submitOnEnter);
		notifyTextInputVisibilityChanged();
	}

	private CarKeyboardOverlay getKeyboardOverlay() {
		if (keyboardOverlay == null) keyboardOverlay = new CarKeyboardOverlay(this);
		return keyboardOverlay;
	}

	@Override
	public FutureSupplier<String> requestTextInput(CharSequence title, CharSequence initialText,
			int inputType) {
		stopInput();
		CarEditText input = new CarEditText(this);
		input.setHint(title);
		input.setSingleLine(true);
		input.setInputType(inputType);
		input.setText(initialText == null ? "" : initialText);
		input.setSelection(input.getText().length());

		CarTextInputSession session = new CarTextInputSession();
		textInputSession = session;
		setActiveInput(input, (TextChangedListener) text -> {
		});
		input.setOnEditorActionListener((view, actionId, event) -> {
			if ((actionId != EditorInfo.IME_ACTION_DONE) &&
					(actionId != EditorInfo.IME_ACTION_GO) &&
					(actionId != EditorInfo.IME_ACTION_SEARCH) &&
					(actionId != EditorInfo.IME_ACTION_SEND) &&
					(actionId != EditorInfo.IME_ACTION_NEXT)) return false;
			if (textInputSession == session) session.submit(input.getText());
			return true;
		});
		startCarInput(input, true);
		session.getResult().onCompletion((value, error) ->
				getWindow().getDecorView().post(() -> finishTextInputSession(session)));
		return session.getResult();
	}

	public void stopInput() {
		inputGeneration++;
		cancelTextInputSession();
		stopInputView();
	}

	private void stopInputView() {
		if (keyboardOverlay != null) keyboardOverlay.dismiss();
		notifyTextInputVisibilityChanged();
		if (activeInput != null) {
			Object draft = activeInput.getTag(me.aap.utils.R.id.preference_input_draft);
			if (draft instanceof CharSequence value) {
				activeInput.setTag(me.aap.utils.R.id.preference_input_draft, null);
				activeInput.setText(value);
				activeInput.setSelection(activeInput.getText().length());
			}
			if (textWatcher != null) activeInput.removeTextChangedListener(textWatcher);
			if (ownsEditorActionListener) activeInput.setOnEditorActionListener(null);
		}

		activeInput = null;
		textWatcher = null;
		ownsEditorActionListener = false;
		a().stopInput();
	}

	private void notifyTextInputVisibilityChanged() {
		MainActivityDelegate delegate = createdDelegate;
		if (delegate != null) delegate.onTextInputVisibilityChanged(isInputActive());
	}

	private void cancelTextInputSession() {
		CarTextInputSession session = textInputSession;
		if (session == null) return;
		textInputSession = null;
		if (!session.isDone()) session.cancel();
	}

	private void finishTextInputSession(CarTextInputSession session) {
		if (textInputSession != session) return;
		textInputSession = null;
		inputGeneration++;
		stopInputView();
	}

	public boolean isInputActive() {
		// The in-app keyboard owns projected text input. The legacy car input manager can
		// remain active after its surface is dismissed and would make the touch interceptor
		// consume every subsequent tap.
		return (keyboardOverlay != null) && keyboardOverlay.isShowing();
	}

	public EditText createEditText(Context ctx) {
		CarEditText et = new CarEditText(ctx);
		et.setOnClickListener(v -> {
			if ((keyboardOverlay == null) || !keyboardOverlay.isShowing()) {
				cancelTextInputSession();
				inputGeneration++;
				setActiveEmbeddedInput(et);
				et.requestFocus();
				showKeyboardOverlay(et, false);
			}
		});
		return et;
	}

	@Override
	public boolean setTextInput(String text) {
		if (activeInput == null) return false;
		activeInput.setText(text);
		CarTextInputSession session = textInputSession;
		if (session == null) stopInput();
		else session.submit(text);
		return true;
	}

	/**
	 * Completes the projected keyboard session without routing through the car
	 * restricted edit text's IME callback chain. That chain is not reliable for
	 * every input variation, notably password fields.
	 */
	boolean submitTextInput(EditText input) {
		if ((input == null) || (input != activeInput)) return false;
		CarTextInputSession session = textInputSession;
		if (session == null) return false;
		boolean submitted = session.submit(input.getText());
		stopInput();
		return submitted;
	}

	@Override
	public boolean onKeyUp(int keyCode, KeyEvent keyEvent) {
		Log.i(keyEvent);
		if ((keyboardOverlay != null) && keyboardOverlay.isShowing()) {
			if (keyCode == KEYCODE_BACK) return true;
		}
		MainActivityDelegate d = delegate.peek();
		if (d == null) return super.onKeyUp(keyCode, keyEvent);

		OverlayMenu activeMenu = d.getActiveMenu();
		if (activeMenu instanceof View menuView && menuView.isAttachedToWindow() && menuView.getVisibility() == View.VISIBLE) {
			if (keyCode == KEYCODE_DPAD_UP || keyCode == KEYCODE_DPAD_DOWN) {
				return true;
			}
			if (keyCode == KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
				return true;
			}
		}

		if (d.getPrefs().useDpadCursor(d)) {
			switch (keyCode) {
				case KEYCODE_DPAD_UP, KEYCODE_DPAD_DOWN, KEYCODE_DPAD_RIGHT, KEYCODE_DPAD_LEFT,
						KEYCODE_DPAD_UP_RIGHT, KEYCODE_DPAD_DOWN_LEFT, KEYCODE_DPAD_DOWN_RIGHT -> {
					Cursor c = (Cursor) findViewById(R.id.cursor);
					if (c != null) c.delayedHide();
					return true;
				}
				case KEYCODE_BACK -> {
					Cursor c = (Cursor) findViewById(R.id.cursor);
					if ((c != null) && c.ignoreBack) {
						c.ignoreBack = false;
						return true;
					}
				}
				case KEYCODE_DPAD_CENTER -> {
					Cursor c = (Cursor) findViewById(R.id.cursor);
					if ((c != null) && c.isFocused()) return c.click();
				}
			}
		}

		return d.onKeyUp(keyCode, keyEvent, super::onKeyUp);
	}

	@Override
	@SuppressWarnings("deprecation")
	public void onBackPressed() {
		getActivityDelegate().onSuccess(MainActivityDelegate::onBackPressed);
	}

	@Override
	public boolean onKeyDown(int keyCode, KeyEvent keyEvent) {
		Log.i(keyEvent);
		if (projectedBackEventFilter.shouldSuppress(keyCode == KEYCODE_BACK,
				keyEvent.getEventTime(), keyEvent.getDeviceId(), SystemClock.uptimeMillis())) return true;
		if ((keyboardOverlay != null) && keyboardOverlay.onKeyDown(keyCode, keyEvent)) return true;
		MainActivityDelegate d = delegate.peek();
		if (d == null) return super.onKeyDown(keyCode, keyEvent);

		OverlayMenu activeMenu = d.getActiveMenu();
		if (activeMenu instanceof View menuView && menuView.isAttachedToWindow() && menuView.getVisibility() == View.VISIBLE) {
			if (keyCode == KEYCODE_DPAD_UP || keyCode == KEYCODE_DPAD_DOWN) {
				int dir = (keyCode == KEYCODE_DPAD_DOWN) ? View.FOCUS_DOWN : View.FOCUS_UP;
				View focused = menuView.findFocus();
				View searchRoot = (focused != null && isDescendant(menuView, focused)) ? focused : menuView;
				View nextFocus = searchRoot.focusSearch(dir);
				if (nextFocus != null && isDescendant(menuView, nextFocus) && nextFocus != focused) {
					nextFocus.requestFocus();
				}
				return true;
			} else if (keyCode == KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
				if (keyEvent.getRepeatCount() == 0) {
					View focused = menuView.findFocus();
					if (focused != null && isDescendant(menuView, focused)) {
						focused.performClick();
					}
				}
				return true;
			}
		}

		if (!d.getPrefs().useDpadCursor(d)) return d.onKeyDown(keyCode, keyEvent, super::onKeyDown);

		float x = 0;
		float y = 0;
		View screen = null;
		Cursor cursor = null;

		switch (keyCode) {
			case KEYCODE_DPAD_UP -> {
				OverlayMenu m = d.getActiveMenu();
				if (m instanceof View v) {
					View f = v.focusSearch(View.FOCUS_UP);
					if (f != null) {
						f.requestFocus();
						return true;
					}
				}
				y = -1;
			}
			case KEYCODE_DPAD_DOWN -> {
				OverlayMenu m = d.getActiveMenu();
				if (m instanceof View v) {
					View f = v.focusSearch(View.FOCUS_DOWN);
					if (f != null) {
						f.requestFocus();
						return true;
					}
				}
				y = 1;
			}
			case KEYCODE_DPAD_LEFT -> x = -1;
			case KEYCODE_DPAD_RIGHT -> x = 1;
			case KEYCODE_DPAD_UP_LEFT -> {
				y = -1;
				x = -1;
			}
			case KEYCODE_DPAD_UP_RIGHT -> {
				y = -1;
				x = 1;
			}
			case KEYCODE_DPAD_DOWN_LEFT -> {
				y = 1;
				x = -1;
			}
			case KEYCODE_DPAD_DOWN_RIGHT -> {
				y = 1;
				x = 1;
			}
			case KEYCODE_BACK -> {
				screen = findViewById(R.id.main_activity);
				cursor = screen.findViewById(R.id.cursor);
				if ((cursor == null) || cursor.isFocused())
					return d.onKeyDown(keyCode, keyEvent, super::onKeyDown);
				cursor.ignoreBack = true;
			}
			case KEYCODE_DPAD_CENTER -> {
				screen = findViewById(R.id.main_activity);
				cursor = screen.findViewById(R.id.cursor);
				if (cursor == null) return d.onKeyDown(keyCode, keyEvent, super::onKeyDown);
			}
			default -> {return d.onKeyDown(keyCode, keyEvent, super::onKeyDown);}
		}

		if (screen == null) {
			screen = findViewById(R.id.main_activity);
			cursor = screen.findViewById(R.id.cursor);
		}

		int w = screen.getWidth();
		int h = screen.getHeight();

		if (cursor == null) {
			cursor = new Cursor(d, (int) (Math.min(w, h) * 0.05f));
			((ViewGroup) screen).addView(cursor);
			cursor.show(w / 2f, h / 2f);
		} else if (!cursor.isVisible()) {
			cursor.show(cursor.getX(), cursor.getY());
		} else {
			int cursorSize = (int) (Math.min(w, h) * 0.05f);
			cursor.move(w, h, x, y, cursorSize / 3f, keyCode);
		}

		return true;
	}

	@Override
	public boolean onKeyLongPress(int keyCode, KeyEvent keyEvent) {
		MainActivityDelegate d = delegate.peek();
		return (d != null) ? d.onKeyLongPress(keyCode, keyEvent, super::onKeyLongPress) :
				super.onKeyLongPress(keyCode, keyEvent);
	}

	private static boolean isDescendant(View root, @Nullable View view) {
		if (view == null) return false;
		if (view == root) return true;
		ViewParent parent = view.getParent();
		while (parent instanceof View pv) {
			if (pv == root) return true;
			parent = pv.getParent();
		}
		return false;
	}

	private final class Cursor extends AppCompatImageView
			implements View.OnClickListener, View.OnLongClickListener {
		private final MainActivityDelegate activity;
		private Cancellable move = Cancellable.CANCELED;
		private Cancellable hide = Cancellable.CANCELED;
		private Cancellable resetAccel = Cancellable.CANCELED;
		boolean ignoreBack;
		int accel = 1;

		Cursor(MainActivityDelegate d, int size) {
			super(d.getContext());
			activity = d;
			setId(R.id.cursor);
			setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
			setLayoutParams(new ConstraintLayout.LayoutParams(size, size));
			setImageDrawable(AppCompatResources.getDrawable(d.getContext(), R.drawable.cursor));
			setOnClickListener(this);
			setOnLongClickListener(this);

			Drawable transparent = new ColorDrawable(Color.TRANSPARENT);
			StateListDrawable bg = new StateListDrawable();
			bg.addState(new int[]{android.R.attr.state_focused}, transparent);
			bg.addState(new int[]{}, transparent);
			setBackground(bg);
		}

		boolean isVisible() {
			return getVisibility() == VISIBLE;
		}

		@Override
		public void onClick(View v) {
			click();
		}

		boolean click() {
			delayedHide();
			float x = getX();
			float y = getY();
			if ((keyboardOverlay != null) && keyboardOverlay.dispatchTap(x, y)) return true;
			OverlayMenu m = activity.getActiveMenu();
			if ((m instanceof ViewGroup v) && click(v, x - v.getX(), y - v.getY())) return true;
			click(screen(), x, y);
			return true;
		}

		private boolean click(ViewGroup parent, float cursorX, float cursorY) {
			for (int i = 0, n = parent.getChildCount(); i < n; i++) {
				View v = parent.getChildAt(i);
				if (v.getVisibility() != VISIBLE) continue;
				float x = cursorX - v.getX();
				if ((x > 0) && (x < v.getWidth())) {
					float y = cursorY - v.getY();
					if ((y >= 0) && (y < v.getHeight())) {
						if (v instanceof WebView) {
							touch(v, x, y, true);
							return true;
						}
						if (v instanceof VideoView) {
							touch(v, x, y, false);
							return true;
						}
						if (v.isClickable()) {
							v.performClick();
							v.requestFocus();
							activity.post(this::requestFocus);
							return true;
						}

						if ((v instanceof ViewGroup vg) && click(vg, x, y)) return true;
						touch(v, x, y, false);
						return true;
					}
				}
			}
			return false;
		}

		private void touch(View v, float x, float y, boolean clearFocus) {
			long time = SystemClock.uptimeMillis();
			MotionEvent down = MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, x, y, 0);
			if (clearFocus) {
				clearFocus();
				setVisibility(GONE);
			}
			v.dispatchTouchEvent(down);
			down.recycle();
			activity.postDelayed(() -> {
				MotionEvent up = MotionEvent.obtain(time, time + 100, MotionEvent.ACTION_UP, x, y, 0);
				v.dispatchTouchEvent(up);
				up.recycle();
				if (!clearFocus) activity.post(this::requestFocus);
			}, 100);
		}

		@Override
		public boolean onLongClick(View v) {
			delayedHide();
			longClick(screen(), getX(), getY());
			return true;
		}

		private void longClick(ViewGroup parent, float cursorX, float cursorY) {
			for (int i = 0, n = parent.getChildCount(); i < n; i++) {
				View v = parent.getChildAt(i);
				if (v.getVisibility() != VISIBLE) continue;
				float x = cursorX - v.getX();
				if ((x > 0) && (x < v.getWidth())) {
					float y = cursorY - v.getY();
					if ((y >= 0) && (y < v.getHeight())) {
						if (v.isLongClickable()) {
							v.performLongClick();
							activity.post(this::requestFocus);
							return;
						}
						if (v instanceof ViewGroup vg) longClick(vg, x, y);
						return;
					}
				}
			}
		}

		void delayedHide() {
			move.cancel();
			move = Cancellable.CANCELED;
			hide.cancel();
			hide = activity.postDelayed(() -> {
				hide = Cancellable.CANCELED;
				clearFocus();
				setVisibility(GONE);
				MediaItemListView.focusActive(activity.getContext(), null);
			}, 5000);
		}

		void show(float cursorX, float cursorY) {
			setVisibility(VISIBLE);
			animate().x(cursorX).y(cursorY).setDuration(0).start();
		}

		void move(int w, int h, float dx, float dy, float step, int keyCode) {
			move.cancel();
			move = activity.postDelayed(() -> move(w, h, dx, dy, step, keyCode), 50);

			float cursorX = getX() + (step * dx * accel);
			float cursorY = getY() + (step * dy * accel);
			cursorX = Math.max(0, Math.min(w - step, cursorX));
			cursorY = Math.max(0, Math.min(h - step, cursorY));

			if (resetAccel.cancel()) accel += 1;
			resetAccel = activity.postDelayed(() -> {
				resetAccel = Cancellable.CANCELED;
				accel = 1;
			}, 200);

			if ((keyCode == KEYCODE_DPAD_UP) && (getY() == 0)) {
				scroll(true);
			} else if ((keyCode == KEYCODE_DPAD_DOWN) && (getY() >= screen().getHeight() - getHeight())) {
				scroll(false);
			}

			requestFocus();
			animate().x(cursorX).y(cursorY).setDuration(0).start();
		}

		private void scroll(boolean up) {
			ActivityFragment f = activity.getActiveFragment();
			if (f == null) return;
			View root = f.getView();
			if (root instanceof ViewGroup vg) scroll(up, vg);
		}

		private boolean scroll(boolean up, View v) {
			if (v instanceof RecyclerView rv) {
				LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
				if (lm == null) return false;
				int pos = lm.findFirstVisibleItemPosition();
				if (up) {
					if (pos > 0) lm.scrollToPositionWithOffset(pos - 1, 0);
				} else {
					if (pos < lm.getItemCount() - 1) lm.scrollToPositionWithOffset(pos + 1, 0);
				}
				return true;
			} else if (v instanceof WebView wv) {
				if (up) wv.pageUp(false);
				else wv.pageDown(false);
				return true;
			} else if (v instanceof ViewGroup vg) {
				for (int i = 0, n = vg.getChildCount(); i < n; i++) {
					if (scroll(up, vg.getChildAt(i))) return true;
				}
			}
			return false;
		}

		private ViewGroup screen() {
			return (ViewGroup) getParent();
		}
	}
}

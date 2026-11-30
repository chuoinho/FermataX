package me.app.fermatax.auto.xf;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import me.aap.fermata.R;
import me.aap.fermata.xf.XfInstallFix;
import me.app.fermatax.auto.carapps.PhoneAppsReport;
import me.app.fermatax.auto.xf.XfInstallFixer.State;

/**
 * Phone-side wizard for fixing the APK install source so Android Auto displays the video/projection
 * app. Tries the zero-ADB Simple installer intent first; if the OEM installer strips the Play Store
 * mark, falls back to Wireless Debugging shared with PhoneApps {@code LocalAdb}.
 */
public final class XfInstallFixActivity extends Activity {
	private enum Way {SIMPLE, WIRELESS, OTHER}

	private static final String STATE_ASKED = "askedNotifications";
	private static final String STATE_ERROR = "simpleError";
	private static final int REQ_INSTALL = 2;
	private final Runnable stateListener = () -> runOnUiThread(this::render);
	private TextView intro;
	private LinearLayout steps;
	private TextView body;
	private Button primary;
	private Button secondary;
	private String simpleError;
	private LinearLayout codeRow;
	private EditText code;
	private boolean askedNotifications;
	private boolean devOn;

	@Override
	protected void onCreate(Bundle b) {
		super.onCreate(b);
		if (b != null) {
			askedNotifications = b.getBoolean(STATE_ASKED);
			simpleError = b.getString(STATE_ERROR);
		}
		float dp = getResources().getDisplayMetrics().density;
		int pad = Math.round(24 * dp);
		LinearLayout column = new LinearLayout(this);
		column.setOrientation(LinearLayout.VERTICAL);
		column.setPadding(pad, pad, pad, pad);

		TextView title = new TextView(this);
		title.setTextSize(22f);
		title.setAccessibilityHeading(true);
		title.setText(R.string.xf_fix_title);
		column.addView(title);

		intro = new TextView(this);
		intro.setTextSize(16f);
		intro.setPadding(0, pad / 2, 0, 0);
		column.addView(intro);

		steps = new LinearLayout(this);
		steps.setOrientation(LinearLayout.VERTICAL);
		steps.setPadding(0, pad / 2, 0, 0);
		column.addView(steps);

		body = new TextView(this);
		body.setTextSize(16f);
		body.setPadding(0, pad / 2, 0, pad / 2);
		body.setTextIsSelectable(true);
		body.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
		column.addView(body);

		primary = new Button(this);
		primary.setMinHeight(Math.round(48 * dp));
		styleButton(primary);
		column.addView(primary);

		codeRow = new LinearLayout(this);
		codeRow.setOrientation(LinearLayout.HORIZONTAL);
		codeRow.setPadding(0, pad / 2, 0, 0);
		code = new EditText(this);
		code.setHint(R.string.xf_fix_code_hint);
		code.setInputType(InputType.TYPE_CLASS_NUMBER);
		code.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
		code.setMinHeight(Math.round(48 * dp));
		codeRow.addView(code, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
		Button pairNow = new Button(this);
		pairNow.setMinHeight(Math.round(48 * dp));
		pairNow.setText(R.string.xf_fix_pair_btn);
		styleButton(pairNow);
		pairNow.setOnClickListener(v -> {
			String typed = code.getText().toString().trim();
			code.setText("");
			XfInstallFixer.submit(this, typed);
		});
		codeRow.addView(pairNow);
		codeRow.setVisibility(View.GONE);
		column.addView(codeRow);

		secondary = new Button(this);
		secondary.setMinHeight(Math.round(48 * dp));
		secondary.setVisibility(View.GONE);
		LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(
				LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
		gap.topMargin = pad;
		column.addView(secondary, gap);

		ScrollView scroll = new ScrollView(this);
		scroll.addView(column);
		ViewCompat.setOnApplyWindowInsetsListener(scroll, (v, insets) -> {
			Insets bars = insets.getInsets(
					WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
			v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
			return WindowInsetsCompat.CONSUMED;
		});
		setContentView(scroll);
	}

	private void styleButton(Button button) {
		android.util.TypedValue accent = new android.util.TypedValue();
		if (!getTheme().resolveAttribute(androidx.appcompat.R.attr.colorAccent, accent, true)) return;
		int fill = accent.data | 0xFF000000;
		button.setBackgroundTintList(ColorStateList.valueOf(fill));
		button.setTextColor((ColorUtils.calculateContrast(Color.BLACK, fill) >=
				ColorUtils.calculateContrast(Color.WHITE, fill)) ? Color.BLACK : Color.WHITE);
	}

	@Override
	protected void onSaveInstanceState(Bundle out) {
		super.onSaveInstanceState(out);
		out.putBoolean(STATE_ASKED, askedNotifications);
		out.putString(STATE_ERROR, simpleError);
	}

	@Override
	protected void onStart() {
		super.onStart();
		XfInstallFixer.addListener(stateListener);
	}

	@Override
	protected void onResume() {
		super.onResume();
		devOn = readDeveloperOptions();
		advance();
		render();
	}

	@Override
	protected void onStop() {
		XfInstallFixer.removeListener(stateListener);
		super.onStop();
	}

	private boolean developerOptionsOn() {
		return devOn;
	}

	private boolean readDeveloperOptions() {
		if (Settings.Global.getInt(getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1) {
			return true;
		}
		if (Build.VERSION.SDK_INT < 37) return false;
		String usb = PhoneAppsReport.getprop("sys.usb.config");
		return ((usb != null) && usb.contains("adb")) ||
				"running".equals(PhoneAppsReport.getprop("init.svc.adbd"));
	}

	private Way way() {
		if (!XfInstallFix.simpleFailed(this)) return Way.SIMPLE;
		if (XfInstallFixer.supported() && !XfInstallFix.shellFailed(this)) return Way.WIRELESS;
		return Way.OTHER;
	}

	private void advance() {
		if ((way() != Way.WIRELESS) || !XfInstallFix.offered(this) || !developerOptionsOn()) return;
		switch (XfInstallFixer.state()) {
			case IDLE, NO_WIRELESS -> XfInstallFixer.start(this);
			case NOTIFICATIONS_OFF, WAITING_CODE, WRONG_CODE, PAIR_FAILED -> XfInstallFixer.askAgain(this);
			default -> {
			}
		}
	}

	private void render() {
		if (isFinishing()) return;
		Way way = way();
		codeRow.setVisibility(View.GONE);
		secondary.setVisibility(View.GONE);
		if (!XfInstallFix.offered(this)) {
			intro.setVisibility(View.GONE);
			steps.setVisibility(View.GONE);
			show(getString(R.string.xf_fix_ok), R.string.xf_close, this::finish);
			return;
		}
		intro.setVisibility(View.VISIBLE);
		switch (way) {
			case SIMPLE -> renderSimple();
			case WIRELESS -> renderWireless();
			default -> {
				intro.setText(R.string.xf_fix_intro_other);
				steps.setVisibility(View.GONE);
				show(getString(R.string.xf_fix_other), R.string.xf_close, this::finish);
				showSecondary(R.string.xf_fix_use_simple, this::useSimple);
			}
		}
	}

	private void renderSimple() {
		intro.setText(R.string.xf_fix_intro);
		boolean allowed = getPackageManager().canRequestPackageInstalls();
		showSteps(new int[]{R.string.xf_fix_step_allow, R.string.xf_fix_step_update, R.string.xf_fix_step_reopen},
				new boolean[]{allowed, false, false});
		if (simpleError != null) {
			show(getString(R.string.xf_fix_simple_failed) + "\n\n" + simpleError, R.string.xf_fix_try_again,
					this::reinstall);
			showSecondary(XfInstallFixer.supported() ? R.string.xf_fix_use_wireless : R.string.xf_fix_other_ways, () -> {
				simpleError = null;
				XfInstallFix.skipSimple(this);
				advance();
				render();
			});
		} else if (!allowed) {
			show(getString(R.string.xf_fix_allow_off), R.string.xf_fix_open_allow, this::openInstallSetting);
		} else {
			show(getString(R.string.xf_fix_simple_ready), R.string.xf_fix_reinstall, this::reinstall);
		}
	}

	private void useSimple() {
		simpleError = null;
		XfInstallFix.resetFailed(this);
		XfInstallFixer.reset(this);
		render();
	}

	private void reinstall() {
		simpleError = null;
		try {
			XfApkProvider.apk(this);
			Intent in = XfInstallFixer.installIntent(this)
					.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
					.putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, XfInstallFix.PLAY_STORE)
					.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
					.putExtra(Intent.EXTRA_RETURN_RESULT, true);
			if (XfInstallFixer.hasOtherInstaller(this)) {
				ComponentName system = XfInstallFixer.systemInstaller(this);
				if (system == null) throw new IllegalStateException("No system package installer was found");
				in.setPackage(system.getPackageName());
			}
			XfInstallFix.markStarted(this, XfInstallFix.WAY_SIMPLE);
			startActivityForResult(in, REQ_INSTALL);
			XfInstallFix.handedOver();
		} catch (Exception ex) {
			XfInstallFix.clearStarted(this);
			simpleError = ex.getClass().getSimpleName() + ": " + ex.getMessage();
		}
		render();
	}

	@Override
	protected void onActivityResult(int request, int result, Intent data) {
		super.onActivityResult(request, result, data);
		if (request != REQ_INSTALL) return;
		XfInstallFix.clearStarted(this);
		if (result == RESULT_FIRST_USER) {
			int code = (data == null) ? 0 : data.getIntExtra("android.intent.extra.INSTALL_RESULT", 0);
			simpleError = "Install failed (" + code + ")";
		} else if ((result == RESULT_OK) && XfInstallFix.needed(this)) {
			XfInstallFix.skipSimple(this);
		}
		render();
	}

	private void openInstallSetting() {
		try {
			startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
					Uri.parse("package:" + getPackageName())));
		} catch (ActivityNotFoundException ex) {
			Toast.makeText(this, R.string.xf_fix_no_settings, Toast.LENGTH_LONG).show();
		}
	}

	private void renderWireless() {
		State s = XfInstallFixer.state();
		intro.setText(R.string.xf_fix_intro_wireless);
		if (!XfInstallFixer.busy()) showSecondary(R.string.xf_fix_use_simple, this::useSimple);
		boolean dev = developerOptionsOn();
		codeRow.setVisibility((dev && ((s == State.WAITING_CODE) || (s == State.WRONG_CODE) ||
				(s == State.PAIR_FAILED))) ? View.VISIBLE : View.GONE);
		boolean wireless = dev && (s != State.IDLE) && (s != State.CHECKING) && (s != State.NO_WIRELESS);
		boolean installing = s == State.INSTALLING;
		boolean paired = wireless && (installing || (s == State.FAILED));
		showSteps(new int[]{R.string.xf_fix_step_dev, R.string.xf_fix_step_wifi, R.string.xf_fix_step_pair,
				R.string.xf_fix_step_install}, new boolean[]{dev, wireless, paired, false});

		String pair = getString(R.string.xf_fix_pair);
		Runnable again = () -> {
			XfInstallFixer.reset(this);
			advance();
			render();
		};
		if (s == State.FAILED) {
			show(failure(XfInstallFixer.detail()), R.string.xf_fix_try_again, again);
		} else if (installing) {
			show(getString(R.string.xf_fix_installing), R.string.xf_fix_try_again, again);
		} else if (!dev) {
			show(getString(R.string.xf_fix_dev_off), R.string.xf_fix_open_about,
					() -> open(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)));
		} else if (s == State.NO_WIRELESS) {
			show(getString(R.string.xf_fix_wifi_off), R.string.xf_fix_open_dev, this::openDeveloperOptions);
		} else if (s == State.NOTIFICATIONS_OFF) {
			show(getString(R.string.xf_fix_notif_off), R.string.xf_fix_allow_notif, this::allowNotifications);
		} else if (s == State.WAITING_CODE) {
			show(pair, R.string.xf_fix_open_dev, this::openDeveloperOptions);
		} else if (s == State.WRONG_CODE) {
			show(getString(R.string.xf_fix_wrong_code) + "\n\n" + pair, R.string.xf_fix_open_dev,
					this::openDeveloperOptions);
		} else if (s == State.PAIR_FAILED) {
			show(getString(R.string.xf_fix_pair_failed) + "\n\n" + pair, R.string.xf_fix_open_dev,
					this::openDeveloperOptions);
		} else {
			show(getString(R.string.xf_fix_working), 0, null);
		}
	}

	private String failure(String detail) {
		boolean blocked = detail.contains("USER_RESTRICTED") || detail.contains("SecurityException");
		return getString(blocked ? R.string.xf_fix_failed_restricted : R.string.xf_fix_failed) + "\n\n" + detail;
	}

	private void showSecondary(int label, Runnable action) {
		secondary.setVisibility(View.VISIBLE);
		secondary.setText(label);
		secondary.setOnClickListener(v -> action.run());
	}

	private void openDeveloperOptions() {
		open(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
				.putExtra(":settings:fragment_args_key", "toggle_adb_wireless"));
	}

	private void allowNotifications() {
		if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) && !askedNotifications &&
				(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)) {
			askedNotifications = true;
			requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
		} else {
			open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
					.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
		}
	}

	@Override
	public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
		super.onRequestPermissionsResult(code, permissions, results);
		advance();
		render();
	}

	private void showSteps(int[] labels, boolean[] done) {
		steps.setVisibility(View.VISIBLE);
		steps.removeAllViews();
		float dp = getResources().getDisplayMetrics().density;
		boolean currentShown = false;
		for (int i = 0; i < labels.length; i++) {
			TextView row = new TextView(this);
			row.setTextSize(16f);
			row.setPadding(0, Math.round(6 * dp), 0, Math.round(6 * dp));
			String label = getString(labels[i]);
			if (done[i] && !currentShown) {
				row.setText("✓  " + label);
			} else if (!currentShown) {
				currentShown = true;
				row.setText("▶  " + label);
				row.setTypeface(Typeface.DEFAULT_BOLD);
			} else {
				row.setText("○  " + label);
			}
			steps.addView(row);
		}
	}

	private void show(String text, int label, Runnable action) {
		body.setText(text);
		primary.setVisibility((label == 0) ? View.GONE : View.VISIBLE);
		if (label != 0) primary.setText(label);
		primary.setOnClickListener((action == null) ? null : v -> action.run());
	}

	private void open(Intent intent) {
		try {
			startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK |
					Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT));
		} catch (ActivityNotFoundException ex) {
			Toast.makeText(this, R.string.xf_fix_no_settings, Toast.LENGTH_LONG).show();
		}
	}
}

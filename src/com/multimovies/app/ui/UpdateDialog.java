package com.multimovies.app.ui;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.multimovies.app.update.UpdateManager;

import java.io.File;
import java.util.Locale;

/** Liquid Glass popup dialog shown automatically when a pushed GitHub release update is available. */
public final class UpdateDialog {

    private UpdateDialog() {
    }

    public static void show(final Activity activity, final UpdateManager manager,
                            final UpdateManager.ReleaseInfo info) {
        if (activity == null || activity.isFinishing() || info == null) {
            return;
        }
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(GlassStyle.dp(activity, 20), GlassStyle.dp(activity, 20),
                GlassStyle.dp(activity, 20), GlassStyle.dp(activity, 16));
        card.setBackground(GlassStyle.glassPanel(activity, 26, 0xEC111622, 0x48FFFFFF));

        TextView badge = new TextView(activity);
        badge.setText("UPDATE AVAILABLE");
        badge.setTextColor(GlassStyle.COLOR_ACCENT);
        badge.setTextSize(10.5f);
        badge.setLetterSpacing(0.12f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(badge);

        TextView title = new TextView(activity);
        title.setText(info.title != null && !info.title.isEmpty()
                ? info.title : ("MultiMovies v" + info.versionName));
        title.setTextColor(Color.WHITE);
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, GlassStyle.dp(activity, 4), 0, 0);
        card.addView(title);

        String sizeTxt = info.apkSizeBytes > 0
                ? String.format(Locale.US, " · %.1f MB", info.apkSizeBytes / (1024.0 * 1024.0))
                : "";
        TextView ver = new TextView(activity);
        ver.setText("Installed v" + manager.getInstalledVersionName()
                + "  →  New v" + info.versionName + sizeTxt);
        ver.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
        ver.setTextSize(12.5f);
        ver.setPadding(0, GlassStyle.dp(activity, 4), 0, GlassStyle.dp(activity, 10));
        card.addView(ver);

        if (info.changelog != null && !info.changelog.trim().isEmpty()) {
            ScrollView notesScroll = new ScrollView(activity);
            TextView notes = new TextView(activity);
            notes.setText(info.changelog.trim());
            notes.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
            notes.setTextSize(13);
            notes.setLineSpacing(0, 1.3f);
            notes.setPadding(GlassStyle.dp(activity, 12), GlassStyle.dp(activity, 10),
                    GlassStyle.dp(activity, 12), GlassStyle.dp(activity, 10));
            notesScroll.addView(notes);
            notesScroll.setBackground(GlassStyle.glassPanel(activity, 14, 0x22FFFFFF, 0x26FFFFFF));
            LinearLayout.LayoutParams nsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, GlassStyle.dp(activity, 130));
            nsLp.bottomMargin = GlassStyle.dp(activity, 12);
            card.addView(notesScroll, nsLp);
        }

        final ProgressBar progress = new ProgressBar(activity, null,
                android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassStyle.dp(activity, 6));
        prLp.bottomMargin = GlassStyle.dp(activity, 8);
        card.addView(progress, prLp);

        final TextView statusTv = new TextView(activity);
        statusTv.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
        statusTv.setTextSize(12);
        statusTv.setVisibility(View.GONE);
        statusTv.setPadding(0, 0, 0, GlassStyle.dp(activity, 8));
        card.addView(statusTv);

        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);

        final TextView laterBtn = new TextView(activity);
        laterBtn.setText("Later");
        laterBtn.setTextColor(Color.WHITE);
        laterBtn.setTextSize(13.5f);
        laterBtn.setTypeface(Typeface.DEFAULT_BOLD);
        laterBtn.setGravity(Gravity.CENTER);
        laterBtn.setPadding(GlassStyle.dp(activity, 16), GlassStyle.dp(activity, 11),
                GlassStyle.dp(activity, 16), GlassStyle.dp(activity, 11));
        laterBtn.setBackground(GlassStyle.glassPanel(activity, 18, 0x22FFFFFF, 0x36FFFFFF));
        laterBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        btnRow.addView(laterBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView updateBtn = new TextView(activity);
        updateBtn.setText("Update Now");
        updateBtn.setTextColor(Color.WHITE);
        updateBtn.setTextSize(13.5f);
        updateBtn.setTypeface(Typeface.DEFAULT_BOLD);
        updateBtn.setGravity(Gravity.CENTER);
        updateBtn.setPadding(GlassStyle.dp(activity, 16), GlassStyle.dp(activity, 11),
                GlassStyle.dp(activity, 16), GlassStyle.dp(activity, 11));
        updateBtn.setBackground(GlassStyle.tintedAccentButton(activity, 18));
        LinearLayout.LayoutParams ubLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f);
        ubLp.leftMargin = GlassStyle.dp(activity, 10);

        updateBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                updateBtn.setEnabled(false);
                updateBtn.setText("Downloading…");
                progress.setVisibility(View.VISIBLE);
                statusTv.setVisibility(View.VISIBLE);
                statusTv.setText("Starting download…");

                manager.downloadApk(info.apkUrl, new UpdateManager.DownloadCallback() {
                    @Override
                    public void onProgress(int percent, long downloadedBytes, long totalBytes) {
                        if (percent >= 0) {
                            progress.setIndeterminate(false);
                            progress.setProgress(percent);
                            statusTv.setText(String.format(Locale.US,
                                    "Downloading… %d%% (%.1f MB)", percent,
                                    downloadedBytes / (1024.0 * 1024.0)));
                        } else {
                            progress.setIndeterminate(true);
                            statusTv.setText(String.format(Locale.US,
                                    "Downloading… %.1f MB", downloadedBytes / (1024.0 * 1024.0)));
                        }
                    }

                    @Override
                    public void onReady(final File apkFile) {
                        progress.setProgress(100);
                        statusTv.setText("Ready to install");
                        updateBtn.setEnabled(true);
                        updateBtn.setText("Install Update");
                        updateBtn.setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v2) {
                                UpdateManager.installApk(activity, apkFile);
                            }
                        });
                        UpdateManager.installApk(activity, apkFile);
                    }

                    @Override
                    public void onError(String message) {
                        updateBtn.setEnabled(true);
                        updateBtn.setText("Retry Update");
                        progress.setVisibility(View.GONE);
                        statusTv.setText("Download failed: " + message);
                        Toast.makeText(activity, "Update failed: " + message, Toast.LENGTH_LONG).show();
                    }
                });
            }
        });

        btnRow.addView(updateBtn, ubLp);
        card.addView(btnRow);

        int width = Math.min(GlassStyle.dp(activity, 360),
                Math.round(activity.getResources().getDisplayMetrics().widthPixels * 0.90f));
        dialog.setContentView(card, new ViewGroup.LayoutParams(
                width, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog.show();
    }
}

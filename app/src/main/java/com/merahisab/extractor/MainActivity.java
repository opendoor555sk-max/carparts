package com.merahisab.extractor;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class MainActivity extends Activity {
    static class App { String name, pkg, ver; ApplicationInfo info; Drawable icon; }

    private final List<App> all = new ArrayList<>();
    private final List<App> shown = new ArrayList<>();
    private BaseAdapter adapter;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        int p = dp(12);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(p, p, p, 0);
        EditText search = new EditText(this);
        search.setHint("App ka naam dhoondhein (jaise Mera Hisab)");
        search.setSingleLine(true);
        root.addView(search);
        ListView list = new ListView(this);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        adapter = new BaseAdapter() {
            public int getCount() { return shown.size(); }
            public Object getItem(int i) { return shown.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int i, View v, ViewGroup g) {
                App a = shown.get(i);
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setPadding(0, dp(10), 0, dp(10));
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                ImageView iv = new ImageView(MainActivity.this);
                iv.setImageDrawable(a.icon);
                row.addView(iv, new LinearLayout.LayoutParams(dp(44), dp(44)));
                TextView tv = new TextView(MainActivity.this);
                tv.setText(a.name + "\n" + a.pkg + "  v" + a.ver);
                tv.setTextSize(15);
                tv.setPadding(dp(12), 0, 0, 0);
                row.addView(tv);
                return row;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, pos, id) -> extract(shown.get(pos)));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            public void onTextChanged(CharSequence s, int a, int c, int d) {}
            public void afterTextChanged(Editable s) { filter(s.toString()); }
        });
        loadApps();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void loadApps() {
        Toast.makeText(this, "Apps load ho rahe hain...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            List<App> tmp = new ArrayList<>();
            for (PackageInfo pi : pm.getInstalledPackages(0)) {
                ApplicationInfo ai = pi.applicationInfo;
                if (ai == null || (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                App a = new App();
                a.info = ai; a.pkg = pi.packageName; a.ver = String.valueOf(pi.versionName);
                a.name = String.valueOf(ai.loadLabel(pm));
                a.icon = ai.loadIcon(pm);
                tmp.add(a);
            }
            Collections.sort(tmp, (x, y) -> x.name.compareToIgnoreCase(y.name));
            ui.post(() -> { all.clear(); all.addAll(tmp); filter(""); });
        }).start();
    }

    private void filter(String q) {
        shown.clear();
        String s = q.toLowerCase().trim();
        for (App a : all) if (s.isEmpty() || a.name.toLowerCase().contains(s) || a.pkg.toLowerCase().contains(s)) shown.add(a);
        adapter.notifyDataSetChanged();
    }

    private void extract(App a) {
        ProgressDialog pd = ProgressDialog.show(this, null, a.name + " ki APK ban rahi hai...", true);
        new Thread(() -> {
            try {
                String[] splits = a.info.splitSourceDirs;
                boolean split = splits != null && splits.length > 0;
                String safe = a.name.replaceAll("[^A-Za-z0-9 ._-]", "").trim().replace(' ', '_');
                if (safe.isEmpty()) safe = a.pkg;
                String fname = safe + "_v" + a.ver.replaceAll("[^A-Za-z0-9._-]", "") + (split ? ".apks" : ".apk");

                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, fname);
                cv.put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive");
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ApkExtractor");
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) throw new Exception("File nahi ban saki");
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (!split) {
                        copy(new File(a.info.sourceDir), out);
                    } else {
                        try (ZipOutputStream zip = new ZipOutputStream(out)) {
                            addZip(zip, new File(a.info.sourceDir), "base.apk");
                            for (String sp : splits) { File f = new File(sp); addZip(zip, f, f.getName()); }
                        }
                    }
                }
                final String fn = fname;
                ui.post(() -> { pd.dismiss(); done(uri, fn); });
            } catch (Exception e) {
                ui.post(() -> { pd.dismiss(); Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show(); });
            }
        }).start();
    }

    private void addZip(ZipOutputStream zip, File f, String name) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        try (InputStream in = new FileInputStream(f)) { byte[] buf = new byte[65536]; int n; while ((n = in.read(buf)) > 0) zip.write(buf, 0, n); }
        zip.closeEntry();
    }

    private void copy(File f, OutputStream out) throws Exception {
        try (InputStream in = new FileInputStream(f)) { byte[] buf = new byte[65536]; int n; while ((n = in.read(buf)) > 0) out.write(buf, 0, n); }
    }

    private void done(Uri uri, String fname) {
        new AlertDialog.Builder(this)
            .setTitle("APK ban gayi")
            .setMessage(fname + "\n\nSave hui: Download/ApkExtractor folder me.")
            .setPositiveButton("Share karo", (d, w) -> {
                Intent s = new Intent(Intent.ACTION_SEND);
                s.setType("application/vnd.android.package-archive");
                s.putExtra(Intent.EXTRA_STREAM, uri);
                s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(s, "APK bhejein"));
            })
            .setNegativeButton("Theek hai", null)
            .show();
    }
}

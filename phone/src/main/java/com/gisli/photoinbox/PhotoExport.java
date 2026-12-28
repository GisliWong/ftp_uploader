package com.gisli.photoinbox;

import android.app.Activity;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.io.InputStream;
import java.io.IOException;
import java.io.OutputStream;

/** An invisible framework fragment keeps the document picker result local to the gallery. */
@SuppressWarnings("deprecation")
public final class PhotoExport extends Fragment {
    private static final String TAG = "PhotoExport";
    private static final int REQUEST = 100;

    public PhotoExport() { }

    static void save(Activity activity, PhotoEntry source) {
        FragmentManager manager = activity.getFragmentManager();
        if (manager.isStateSaved() || manager.findFragmentByTag(TAG) != null) return;
        PhotoExport export = new PhotoExport();
        Bundle args = new Bundle();
        args.putString("path", source.uri.toString());
        export.setArguments(args);
        manager.beginTransaction().add(export, TAG).commitNow();
        Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(Gallery.isRaw(source) ? "application/octet-stream" : "image/jpeg")
                .putExtra(Intent.EXTRA_TITLE, source.getName());
        try {
            export.startActivityForResult(picker, REQUEST);
        } catch (ActivityNotFoundException error) {
            manager.beginTransaction().remove(export).commit();
            Toast.makeText(activity, "系统没有可用的文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    @Override public void onActivityResult(int request, int result, Intent data) {
        if (request != REQUEST || getActivity() == null) return;
        getFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Context context = getActivity().getApplicationContext();
        Uri destination = data.getData();
        Uri source = Uri.parse(getArguments().getString("path"));
        new Thread(() -> {
            String status;
            try (InputStream in = context.getContentResolver().openInputStream(source);
                 OutputStream out = context.getContentResolver().openOutputStream(destination)) {
                if (out == null) throw new IOException("Document unavailable");
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                status = "已导出原图";
            } catch (IOException | RuntimeException error) {
                status = "导出失败，请检查保存位置和剩余空间";
            }
            String message = status;
            new Handler(Looper.getMainLooper()).post(() ->
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show());
        }, "photo-export").start();
    }
}

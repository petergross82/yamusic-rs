package io.github.spolzermod.yamusicrs;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Журнал ЦАП как файл yamusic-dac.txt: копия в «Загрузки» и вложение в «Поделиться». */
public class DacLog extends ContentProvider {
    private static final String NAME = "yamusic-dac.txt";
    private static final String AUTH = "io.github.spolzermod.yamusicrs.log";
    private static byte[] body = new byte[0];

    /** Положить файл в «Загрузки» и открыть лист отправки с этим файлом. */
    public static void share(Activity activity, String text) {
        byte[] bytes = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
        body = bytes;
        boolean saved = saveDownloads(activity, bytes);
        Uri uri = Uri.parse("content://" + AUTH + "/" + NAME);
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.putExtra(Intent.EXTRA_SUBJECT, NAME);
        send.setClipData(ClipData.newRawUri(NAME, uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        String note = saved ? "Файл " + NAME + " в «Загрузках»" : "Не удалось записать в «Загрузки»";
        activity.runOnUiThread(() -> {
            Toast.makeText(activity, note, Toast.LENGTH_LONG).show();
            activity.startActivity(Intent.createChooser(send, "Журнал ЦАП"));
        });
    }

    private static boolean saveDownloads(Activity activity, byte[] bytes) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                android.content.ContentResolver resolver = activity.getContentResolver();
                Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                resolver.delete(collection, MediaStore.MediaColumns.DISPLAY_NAME + "=?", new String[] {NAME});
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, NAME);
                values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                Uri item = resolver.insert(collection, values);
                if (item == null) {
                    return false;
                }
                try (OutputStream out = resolver.openOutputStream(item)) {
                    if (out == null) {
                        return false;
                    }
                    out.write(bytes);
                }
                values.clear();
                values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                resolver.update(item, values, null, null);
                return true;
            }
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) {
                return false;
            }
            try (FileOutputStream out = new FileOutputStream(new File(dir, NAME))) {
                out.write(bytes);
            }
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        MatrixCursor cursor = new MatrixCursor(new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        cursor.addRow(new Object[] {NAME, body.length});
        return cursor;
    }

    @Override
    public String getType(Uri uri) {
        return "text/plain";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws java.io.FileNotFoundException {
        final ParcelFileDescriptor[] pipe;
        try {
            pipe = ParcelFileDescriptor.createPipe();
        } catch (java.io.IOException e) {
            throw new java.io.FileNotFoundException(e.getMessage());
        }
        byte[] data = body;
        new Thread(() -> {
            try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                out.write(data);
            } catch (Exception ignored) {
            }
        }).start();
        return pipe[0];
    }
}

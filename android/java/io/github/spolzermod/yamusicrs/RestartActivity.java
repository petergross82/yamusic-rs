package io.github.spolzermod.yamusicrs;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Живёт в отдельном процессе и открывает плеер после того, как старый процесс убит. */
public class RestartActivity extends Activity {
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Intent open = new Intent(this, MainActivity.class);
        open.setAction(Intent.ACTION_MAIN);
        open.addCategory(Intent.CATEGORY_LAUNCHER);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(open);
        finish();
    }
}

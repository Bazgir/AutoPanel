package se.autopanel.link;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * Stands in for Open Headunit's own main screen. The manifest gives it that screen's component name,
 * so every place in the app that would open the main screen returns to AutoPanel instead.
 */
public class Home extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.addCategory(Intent.CATEGORY_HOME);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i); } catch (RuntimeException ignored) { }
        finish();
        overridePendingTransition(0, 0);
    }
}

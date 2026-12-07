package dev.cxo.filmpack.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.DocumentsContract;

/** The provider owner grants its tree, as the system picker does. */
public final class BatchFixtureGrantActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        grantUriPermission("dev.cxo.filmpack.app",
            DocumentsContract.buildTreeDocumentUri("dev.cxo.filmpack.app.test.batch", "root"),
            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION |
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        finish();
    }
}

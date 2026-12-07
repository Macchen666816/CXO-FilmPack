package dev.cxo.filmpack.app;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/** Standalone test-APK provider; Java avoids relying on the target's Kotlin runtime. */
public final class BatchFixtureDocumentsProvider extends DocumentsProvider {
    private static final String[] COLUMNS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS, Document.COLUMN_SIZE};
    private File directory() {
        File result = new File(getContext().getCacheDir(), "batch-document-fixture");
        result.mkdirs();
        return result;
    }
    private File file(String id) {
        if (id.isEmpty() || id.contains("/") || id.contains("\\") || id.equals(".."))
            throw new IllegalArgumentException("Invalid test document");
        return id.equals("root") ? directory() : new File(directory(), id);
    }
    private void row(MatrixCursor cursor, File file) {
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String column : cursor.getColumnNames()) {
            Object value = null;
            switch (column) {
                case Document.COLUMN_DOCUMENT_ID: value = file.equals(directory()) ? "root" : file.getName(); break;
                case Document.COLUMN_DISPLAY_NAME: value = file.getName(); break;
                case Document.COLUMN_MIME_TYPE: value = file.isDirectory() ? Document.MIME_TYPE_DIR :
                    (file.getName().endsWith(".tif") ? "image/tiff" : "image/jpeg"); break;
                case Document.COLUMN_FLAGS: value = file.isDirectory() ? Document.FLAG_DIR_SUPPORTS_CREATE :
                    Document.FLAG_SUPPORTS_WRITE | Document.FLAG_SUPPORTS_DELETE; break;
                case Document.COLUMN_SIZE: value = file.length(); break;
            }
            row.add(value);
        }
    }
    @Override public boolean onCreate() { return true; }
    @Override public Cursor queryRoots(String[] projection) {
        MatrixCursor cursor = new MatrixCursor(projection == null ? new String[]{Root.COLUMN_ROOT_ID,
            Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_FLAGS} : projection);
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String column : cursor.getColumnNames()) {
            Object value = null;
            switch (column) {
                case Root.COLUMN_ROOT_ID: case Root.COLUMN_DOCUMENT_ID: value = "root"; break;
                case Root.COLUMN_TITLE: value = "Batch test"; break;
                case Root.COLUMN_FLAGS: value = Root.FLAG_SUPPORTS_CREATE; break;
            }
            row.add(value);
        }
        return cursor;
    }
    @Override public Cursor queryDocument(String id, String[] projection) {
        MatrixCursor cursor = new MatrixCursor(projection == null ? COLUMNS : projection);
        row(cursor, file(id));
        return cursor;
    }
    @Override public Cursor queryChildDocuments(String parent, String[] projection, String sortOrder) {
        MatrixCursor cursor = new MatrixCursor(projection == null ? COLUMNS : projection);
        File[] children = file(parent).listFiles();
        if (children != null) for (File child : children) row(cursor, child);
        return cursor;
    }
    @Override public boolean isChildDocument(String parent, String id) {
        return parent.equals("root") && !id.equals("root");
    }
    @Override public String createDocument(String parent, String mime, String name) throws FileNotFoundException {
        if (!parent.equals("root")) throw new IllegalArgumentException("Invalid parent");
        try {
            File result = file(name);
            int dot = name.lastIndexOf('.'), suffix = 1;
            String stem = dot < 0 ? name : name.substring(0, dot);
            String extension = dot < 0 ? "" : name.substring(dot);
            while (!result.createNewFile()) result = file(stem + "-" + suffix++ + extension);
            return result.getName();
        } catch (IOException failure) { throw new FileNotFoundException(failure.toString()); }
    }
    @Override public ParcelFileDescriptor openDocument(String id, String mode, CancellationSignal signal)
        throws FileNotFoundException {
        return ParcelFileDescriptor.open(file(id), ParcelFileDescriptor.parseMode(mode));
    }
    @Override public void deleteDocument(String id) throws FileNotFoundException {
        if (id.equals("root") || !file(id).delete()) throw new FileNotFoundException(id);
    }
}

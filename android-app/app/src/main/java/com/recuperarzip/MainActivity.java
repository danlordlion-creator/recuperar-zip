package com.recuperarzip;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends AppCompatActivity {

    private EditText etZipPath;
    private Button btnPickZip;
    private Button btnRecover;
    private ProgressBar progressBar;
    private TextView tvStatus;
    private Uri selectedZipUri;

    private final ActivityResultLauncher<String[]> pickZipLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    try {
                        getContentResolver().takePersistableUriPermission(
                                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                        );
                    } catch (Exception ignored) {
                    }
                    selectedZipUri = uri;
                    String displayName = queryDisplayName(uri);
                    etZipPath.setText(displayName != null ? displayName : uri.toString());
                    tvStatus.setText("Archivo seleccionado. Listo para recuperar.");
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        etZipPath = findViewById(R.id.etZipPath);
        btnPickZip = findViewById(R.id.btnPickZip);
        btnRecover = findViewById(R.id.btnRecover);
        progressBar = findViewById(R.id.progressBar);
        tvStatus = findViewById(R.id.tvStatus);

        etZipPath.setText(new File(Environment.getExternalStorageDirectory(), "Download/archivo.zip").getAbsolutePath());

        btnPickZip.setOnClickListener(v ->
                pickZipLauncher.launch(new String[]{"application/zip", "application/x-zip-compressed", "*/*"})
        );

        btnRecover.setOnClickListener(v -> {
            String path = etZipPath.getText().toString().trim();
            Uri uriToUse = selectedZipUri;

            btnPickZip.setEnabled(false);
            btnRecover.setEnabled(false);
            progressBar.setProgress(0);
            tvStatus.setText("Procesando...");

            new Thread(() -> {
                String resultado = extraerZip(path, uriToUse);
                runOnUiThread(() -> {
                    tvStatus.setText(resultado);
                    progressBar.setProgress(100);
                    btnPickZip.setEnabled(true);
                    btnRecover.setEnabled(true);
                });
            }).start();
        });
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    return cursor.getString(idx);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private String extraerZip(String zipPath, Uri zipUri) {
        String baseName = "archivo";
        File parentDir = null;

        if (zipUri != null) {
            String displayName = queryDisplayName(zipUri);
            if (displayName != null && !displayName.trim().isEmpty()) {
                baseName = displayName.trim().replace(".zip", "");
            }
        } else {
            File zipFile = new File(zipPath);
            if (!zipFile.exists()) {
                return "No se encontro el archivo: " + zipPath;
            }
            if (!zipFile.canRead()) {
                return "Sin permiso de lectura para la ruta. Usa 'Seleccionar ZIP'.";
            }
            parentDir = zipFile.getParentFile();
            baseName = zipFile.getName().replace(".zip", "");
        }

        String folderName = "recuperado_" + baseName;
        File outDir = (parentDir != null) ? new File(parentDir, folderName) : null;

        if (outDir == null || (!outDir.exists() && !outDir.mkdirs())) {
            File baseDir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (baseDir == null) {
                baseDir = getFilesDir();
            }
            outDir = new File(baseDir, folderName);
            if (!outDir.exists() && !outDir.mkdirs()) {
                return "No se pudo crear carpeta de salida.";
            }
        }

        int recuperados = 0;
        byte[] buffer = new byte[8192];

        try (InputStream rawIn = (zipUri != null)
                ? getContentResolver().openInputStream(zipUri)
                : new FileInputStream(new File(zipPath))) {

            if (rawIn == null) {
                return "No se pudo abrir el flujo de lectura del ZIP.";
            }

            try (ZipInputStream zis = new ZipInputStream(rawIn)) {
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    File outFile = new File(outDir, entry.getName());
                    String outCanonical = outDir.getCanonicalPath();
                    String targetCanonical = outFile.getCanonicalPath();
                    if (!targetCanonical.startsWith(outCanonical + File.separator)) {
                        continue;
                    }

                    if (entry.isDirectory()) {
                        outFile.mkdirs();
                    } else {
                        File parent = outFile.getParentFile();
                        if (parent != null && !parent.exists()) {
                            parent.mkdirs();
                        }
                        try (FileOutputStream fos = new FileOutputStream(outFile)) {
                            int len;
                            while ((len = zis.read(buffer)) > 0) {
                                fos.write(buffer, 0, len);
                            }
                        }
                        recuperados++;
                    }
                    zis.closeEntry();
                }
            }
        } catch (Exception e) {
            return "Error: " + e.getMessage() + "\nCarpeta: " + outDir.getAbsolutePath();
        }

        return "Completado. Archivos extraidos: " + recuperados + "\nCarpeta: " + outDir.getAbsolutePath();
    }
}

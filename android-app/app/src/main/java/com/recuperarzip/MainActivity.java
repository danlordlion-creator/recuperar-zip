package com.recuperarzip;

import android.os.Bundle;
import android.os.Environment;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends AppCompatActivity {

    private EditText etZipPath;
    private Button btnRecover;
    private ProgressBar progressBar;
    private TextView tvStatus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        etZipPath = findViewById(R.id.etZipPath);
        btnRecover = findViewById(R.id.btnRecover);
        progressBar = findViewById(R.id.progressBar);
        tvStatus = findViewById(R.id.tvStatus);

        etZipPath.setText(new File(Environment.getExternalStorageDirectory(), "Download/archivo.zip").getAbsolutePath());

        btnRecover.setOnClickListener(v -> {
            String path = etZipPath.getText().toString().trim();
            btnRecover.setEnabled(false);
            progressBar.setProgress(0);
            tvStatus.setText("Procesando...");

            new Thread(() -> {
                String resultado = extraerZip(path);
                runOnUiThread(() -> {
                    tvStatus.setText(resultado);
                    progressBar.setProgress(100);
                    btnRecover.setEnabled(true);
                });
            }).start();
        });
    }

    private String extraerZip(String zipPath) {
        File zipFile = new File(zipPath);
        if (!zipFile.exists()) {
            return "No se encontro el archivo: " + zipPath;
        }

        String folderName = "recuperado_" + zipFile.getName().replace(".zip", "");
        File outDir = new File(zipFile.getParentFile(), folderName);
        if (!outDir.exists() && !outDir.mkdirs()) {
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

        try (InputStream fis = new FileInputStream(zipFile);
             ZipInputStream zis = new ZipInputStream(fis)) {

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
            return "Listo. Entradas extraidas: " + recuperados + "\nCarpeta: " + outDir.getAbsolutePath();
        } catch (Exception e) {
            return "Parcial/Error: " + e.getMessage() + "\nCarpeta: " + outDir.getAbsolutePath();
        }
    }
}

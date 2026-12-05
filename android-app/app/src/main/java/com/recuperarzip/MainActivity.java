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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.Inflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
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

    private InputStream openZipStream(String zipPath, Uri zipUri) throws Exception {
        if (zipUri != null) {
            return getContentResolver().openInputStream(zipUri);
        }
        File zipFile = new File(zipPath);
        if (!zipFile.exists()) {
            throw new Exception("No se encontro el archivo: " + zipPath);
        }
        if (!zipFile.canRead()) {
            throw new Exception("Sin permiso de lectura para la ruta. Usa 'Seleccionar ZIP'.");
        }
        return new FileInputStream(zipFile);
    }

    private byte[] readAllBytes(String zipPath, Uri zipUri) throws Exception {
        try (InputStream in = openZipStream(zipPath, zipUri)) {
            if (in == null) {
                throw new Exception("No se pudo abrir el flujo de lectura del ZIP.");
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) > 0) {
                bos.write(buf, 0, len);
            }
            return bos.toByteArray();
        }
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
        String zipErrorMsg = null;
        byte[] buffer = new byte[8192];

        try (InputStream rawIn = openZipStream(zipPath, zipUri)) {
            if (rawIn == null) {
                return "No se pudo abrir el flujo de lectura del ZIP.\nCarpeta: " + outDir.getAbsolutePath();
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
        } catch (ZipException ze) {
            zipErrorMsg = ze.getMessage();
        } catch (Exception e) {
            return "Error: " + e.getMessage() + "\nCarpeta: " + outDir.getAbsolutePath();
        }

                                        if (zipErrorMsg != null) {
                                        StringBuilder diag = new StringBuilder();
                                        int rescatados = recuperarPorCabecerasLocalesDiag(zipPath, zipUri, outDir, diag);
                                        String diagStr = diag.toString();
                                        String diagPart = diag.length() > 0 ? "\nDiag: " + diagStr : "";
                                        String folderPart = "\nCarpeta: " + outDir.getAbsolutePath();
                                        if (rescatados > 0) {
                                                return "Recuperacion exitosa. Archivos extraidos: " + rescatados
                                                                + diagPart
                                                                + folderPart;
                                        }
                                        if (diagStr.contains("pin=")) {
                                                return "PIN encontrado en diagnostico."
                                                                + diagPart
                                                                + folderPart;
                                        }
                                        return "Error: " + zipErrorMsg
                                                        + diagPart
                                                        + folderPart;
                                }

        return "Completado. Archivos extraidos: " + recuperados + "\nCarpeta: " + outDir.getAbsolutePath();
    }

    private int recuperarPorCabecerasLocales(String zipPath, Uri zipUri, File outDir) {
        int rescatados = 0;
        try {
            byte[] data = readAllBytes(zipPath, zipUri);
            String outCanonical = outDir.getCanonicalPath();
            int i = 0;

            while (i + 30 <= data.length) {
                if (data[i] == 0x50 && data[i + 1] == 0x4B && data[i + 2] == 0x03 && data[i + 3] == 0x04) {
                    ByteBuffer bb = ByteBuffer.wrap(data, i, Math.min(30, data.length - i))
                            .order(ByteOrder.LITTLE_ENDIAN);
                    int method = bb.getShort(8) & 0xFFFF;
                    long compSize = bb.getInt(18) & 0xFFFFFFFFL;
                    int nameLen = bb.getShort(26) & 0xFFFF;
                    int extraLen = bb.getShort(28) & 0xFFFF;

                    int nameStart = i + 30;
                    int dataStart = nameStart + nameLen + extraLen;
                    if (nameLen <= 0 || nameStart + nameLen > data.length || dataStart > data.length) {
                        i += 4;
                        continue;
                    }

                    String entryName = new String(data, nameStart, nameLen, StandardCharsets.UTF_8)
                            .replace('\\', '/');
                    if (entryName.endsWith("/")) {
                        File dir = new File(outDir, entryName);
                        if (dir.getCanonicalPath().startsWith(outCanonical + File.separator)) {
                            dir.mkdirs();
                        }
                        i = Math.max(i + 4, dataStart);
                        continue;
                    }

                    int nextPk = data.length;
                    for (int k = dataStart; k + 3 < data.length; k++) {
                        if (data[k] == 0x50 && data[k + 1] == 0x4B
                                && (data[k + 2] == 0x03 || data[k + 2] == 0x01 || data[k + 2] == 0x05)) {
                            nextPk = k;
                            break;
                        }
                    }

                    int availLen = Math.max(0, nextPk - dataStart);
                    int cLen = (compSize > 0 && dataStart + compSize <= nextPk) ? (int) compSize : availLen;

                    byte[] payload = null;
                    if (method == 0 && availLen > 0 && dataStart + availLen <= data.length) {
                        int endRaw = dataStart + availLen;
                        for (int p = dataStart; p + 3 < endRaw; p++) {
                            if (data[p] == 0x50 && data[p + 1] == 0x4B
                                    && data[p + 2] == 0x07 && data[p + 3] == 0x08) {
                                endRaw = p;
                                break;
                            }
                        }
                        if (endRaw == dataStart + availLen) {
                            if (endRaw >= 16 && data[endRaw - 16] == 0x50 && data[endRaw - 15] == 0x4B
                                    && data[endRaw - 14] == 0x07 && data[endRaw - 13] == 0x08) {
                                endRaw -= 16;
                            } else if (endRaw >= 12 && data[endRaw - 12] == 0x50 && data[endRaw - 11] == 0x4B
                                    && data[endRaw - 10] == 0x07 && data[endRaw - 9] == 0x08) {
                                endRaw -= 12;
                            }
                        }
                        int rawLen = Math.max(0, endRaw - dataStart);
                        if (rawLen > 0) {
                            payload = new byte[rawLen];
                            System.arraycopy(data, dataStart, payload, 0, rawLen);
                        }
                    } else if (cLen > 0 && dataStart + cLen <= data.length) {
                        if (method == 8) {
                            Inflater inflater = new Inflater(true);
                            inflater.setInput(data, dataStart, cLen);
                            ByteArrayOutputStream out = new ByteArrayOutputStream();
                            byte[] tmp = new byte[4096];
                            try {
                                while (!inflater.finished() && !inflater.needsInput()) {
                                    int count = inflater.inflate(tmp);
                                    if (count == 0 && inflater.needsDictionary()) {
                                        break;
                                    }
                                    out.write(tmp, 0, count);
                                }
                                if (out.size() > 0) {
                                    payload = out.toByteArray();
                                }
                            } catch (Exception ignored) {
                            } finally {
                                inflater.end();
                            }
                        }
                    }

                    if (payload != null && payload.length > 0) {
                        String safeName = entryName.isEmpty()
                                ? ("rescatado_" + (rescatados + 1) + ".bin")
                                : entryName;
                        File outFile = new File(outDir, safeName);
                        if (outFile.getCanonicalPath().startsWith(outCanonical + File.separator)) {
                            File parent = outFile.getParentFile();
                            if (parent != null && !parent.exists()) {
                                parent.mkdirs();
                            }
                            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                                fos.write(payload);
                            }
                            rescatados++;
                        }
                        i = Math.max(dataStart + 1, nextPk);
                        continue;
                    }
                }
                i++;
            }
        } catch (Exception ignored) {
        }
        return rescatados;
    }

    private static final int[] CRC32_TABLE = new int[256];
    static {
        for (int i = 0; i < 256; i++) {
            int c = i;
            for (int k = 0; k < 8; k++) {
                c = ((c & 1) != 0) ? (0xEDB88320 ^ (c >>> 1)) : (c >>> 1);
            }
            CRC32_TABLE[i] = c;
        }
    }

    private int crc32Update(int crc, int b) {
        return CRC32_TABLE[(crc ^ b) & 0xFF] ^ (crc >>> 8);
    }

    private void initZipCryptoKeys(long[] keys, String pwd) {
        keys[0] = 0x12345678L;
        keys[1] = 0x23456789L;
        keys[2] = 0x34567890L;
        byte[] pBytes = pwd.getBytes(StandardCharsets.UTF_8);
        for (byte b : pBytes) {
            updateZipCryptoKeys(keys, b & 0xFF);
        }
    }

    private void updateZipCryptoKeys(long[] keys, int c) {
        int k0 = (int) (keys[0] & 0xFFFFFFFFL);
        k0 = crc32Update(k0, c);
        keys[0] = k0 & 0xFFFFFFFFL;

        keys[1] = (keys[1] + (keys[0] & 0xFFL)) & 0xFFFFFFFFL;
        keys[1] = (keys[1] * 134775813L + 1L) & 0xFFFFFFFFL;

        int k2 = (int) (keys[2] & 0xFFFFFFFFL);
        k2 = crc32Update(k2, (int) ((keys[1] >>> 24) & 0xFFL));
        keys[2] = k2 & 0xFFFFFFFFL;
    }

    private int zipCryptoDecryptByte(long[] keys) {
        int temp = ((int) (keys[2] & 0xFFFFFFFFL)) | 2;
        return ((temp * (temp ^ 1)) >>> 8) & 0xFF;
    }

    private byte[] decryptZipCryptoBytes(byte[] cipherData, int offset, int len, String pin) {
        long[] keys = new long[3];
        initZipCryptoKeys(keys, pin);
        for (int i = 0; i < 12 && offset + i < offset + len; i++) {
            int c = cipherData[offset + i] & 0xFF;
            int plain = c ^ zipCryptoDecryptByte(keys);
            updateZipCryptoKeys(keys, plain);
        }
        int payloadStart = offset + 12;
        int payloadLen = Math.max(0, (offset + len) - payloadStart);
        byte[] out = new byte[payloadLen];
        for (int i = 0; i < payloadLen; i++) {
            int c = cipherData[payloadStart + i] & 0xFF;
            int plain = c ^ zipCryptoDecryptByte(keys);
            updateZipCryptoKeys(keys, plain);
            out[i] = (byte) plain;
        }
        return out;
    }

    private byte[] tryInflateStrict(byte[] deflated) {
        if (deflated == null || deflated.length == 0) return null;
        Inflater inflater = new Inflater(true);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] tmp = new byte[8192];
        try {
            inflater.setInput(deflated, 0, deflated.length);
            while (!inflater.finished()) {
                int count = inflater.inflate(tmp);
                if (count > 0) {
                    baos.write(tmp, 0, count);
                } else if (inflater.needsInput()) {
                    break;
                } else if (inflater.needsDictionary()) {
                    return null;
                } else {
                    break;
                }
            }
            return baos.size() > 0 ? baos.toByteArray() : null;
        } catch (Exception e) {
            return null;
        } finally {
            inflater.end();
        }
    }

    private String findValidPin0000to9999(byte[] encBuf, int method, int checkByte1, int checkByte2, android.widget.TextView statusView) {
        final long maxDurationMs = 6L * 3600L * 1000L;
        final long startTimeMs = android.os.SystemClock.elapsedRealtime();
        if (encBuf == null || encBuf.length <= 12) return null;
        int b1 = checkByte1 & 0xFF;
        int b2 = checkByte2 & 0xFF;
        long[] keys = new long[3];

        for (int n = 0; n <= 9999999; n++) {
            if ((n & 4095) == 0 && (android.os.SystemClock.elapsedRealtime() - startTimeMs) >= maxDurationMs) {
                break;
            }
            final String pin = String.format(java.util.Locale.US, "%07d", n);
            if (statusView != null && (n % 2500 == 0 || n == 9999999)) {
                runOnUiThread(() -> statusView.setText("Probando PIN: " + pin + " / 9999999"));
            }
            initZipCryptoKeys(keys, pin);
            int lastPlain = 0;
            for (int i = 0; i < 12; i++) {
                int c = encBuf[i] & 0xFF;
                int plain = c ^ zipCryptoDecryptByte(keys);
                updateZipCryptoKeys(keys, plain);
                if (i == 11) {
                    lastPlain = plain;
                }
            }
            if (lastPlain != b1 && lastPlain != b2) {
                continue;
            }
            byte[] decrypted = decryptZipCryptoBytes(encBuf, 0, encBuf.length, pin);
            if (decrypted.length == 0) continue;

            if (method == 8) {
                byte[] inflated = tryInflateStrict(decrypted);
                if (inflated != null && inflated.length > 0) {
                    return pin;
                }
            } else if (method == 0 && decrypted.length >= 1036) {
    if (lastPlain == b1) {
        int off = 12;
        int len = decrypted.length - off;
        boolean hasKnownMagic = false;
        if (len >= 12) {
            // MP4/MOV ("ftyp" en bytes 4..7 del payload)
            if (decrypted[off + 4] == 'f' && decrypted[off + 5] == 't'
                    && decrypted[off + 6] == 'y' && decrypted[off + 7] == 'p') {
                hasKnownMagic = true;
            }
            // PDF, PNG, JPEG, RIFF, OGG, ID3, ZIP/PK
            else if ((decrypted[off] == '%' && decrypted[off + 1] == 'P'
                    && decrypted[off + 2] == 'D' && decrypted[off + 3] == 'F')
                    || ((decrypted[off] & 0xFF) == 0x89 && decrypted[off + 1] == 'P'
                    && decrypted[off + 2] == 'N' && decrypted[off + 3] == 'G')
                    || ((decrypted[off] & 0xFF) == 0xFF && (decrypted[off + 1] & 0xFF) == 0xD8
                    && (decrypted[off + 2] & 0xFF) == 0xFF)
                    || (decrypted[off] == 'R' && decrypted[off + 1] == 'I'
                    && decrypted[off + 2] == 'F' && decrypted[off + 3] == 'F')
                    || (decrypted[off] == 'O' && decrypted[off + 1] == 'g'
                    && decrypted[off + 2] == 'g' && decrypted[off + 3] == 'S')
                    || (decrypted[off] == 'I' && decrypted[off + 1] == 'D' && decrypted[off + 2] == '3')
                    || (decrypted[off] == 'P' && decrypted[off + 1] == 'K')) {
                hasKnownMagic = true;
            }
        }

        boolean[] seen = new boolean[256];
        int uniqueBytes = 0;
        int asciiOrSpace = 0;
        int zeroOrFf = 0;
        int repeatedPairs = 0;
        int sampleEnd = Math.min(decrypted.length, off + 256);

        for (int k = off; k < sampleEnd; k++) {
            int v = decrypted[k] & 0xFF;
            if (!seen[v]) {
                seen[v] = true;
                uniqueBytes++;
            }
            if (v == 0x00 || v == 0xFF) {
                zeroOrFf++;
            } else if ((v >= 0x20 && v <= 0x7E) || v == 0x0A || v == 0x0D || v == 0x09) {
                asciiOrSpace++;
            }
            if (k + 2 < sampleEnd && decrypted[k] == decrypted[k + 2]) {
                repeatedPairs++;
            }
        }

        int sampled = Math.max(1, sampleEnd - off);
        boolean looksHealthy = hasKnownMagic
                || (uniqueBytes >= 36 && zeroOrFf <= (sampled / 3) && repeatedPairs <= (sampled / 5))
                || (asciiOrSpace >= (sampled * 3) / 4 && uniqueBytes >= 16);

        if (looksHealthy) {
            return pin;
        }
    }
}
        }
        return null;
    }

    private int recuperarPorCabecerasLocalesDiag(String zipPath, Uri zipUri, File outDir, StringBuilder diag) {
        int rescatados = 0;
        int pkCount = 0;
        int encCount = 0;
        int crakedCount = 0;
        String foundPin = null;
        StringBuilder muestras = new StringBuilder();
        File tempZip = null;
        try {
            tempZip = File.createTempFile("scan_zip_", ".tmp", getCacheDir());
            try (InputStream in = openZipStream(zipPath, zipUri);
                 FileOutputStream tmpOut = new FileOutputStream(tempZip)) {
                if (in == null) {
                    diag.append("No se pudo abrir stream del ZIP");
                    return 0;
                }
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) != -1) {
                    tmpOut.write(buf, 0, n);
                }
            }

            long fileLen = tempZip.length();
            String outCanonical = outDir.getCanonicalPath();

            try (RandomAccessFile raf = new RandomAccessFile(tempZip, "r")) {
                long pos = 0;
                byte[] headerBuf = new byte[30];
                byte[] window = new byte[65536];

                while (pos + 30 <= fileLen) {
                    raf.seek(pos);
                    if (raf.read() == 0x50 && raf.read() == 0x4B && raf.read() == 0x03 && raf.read() == 0x04) {
                        pkCount++;
                        raf.seek(pos);
                        int hRead = raf.read(headerBuf);
                        if (hRead < 30) break;

                        ByteBuffer bb = ByteBuffer.wrap(headerBuf).order(ByteOrder.LITTLE_ENDIAN);
                        int flags = bb.getShort(6) & 0xFFFF;
                        int method = bb.getShort(8) & 0xFFFF;
                        int modTime = bb.getShort(10) & 0xFFFF;
                        long crc32 = bb.getInt(14) & 0xFFFFFFFFL;
                        long compSize = bb.getInt(18) & 0xFFFFFFFFL;
                        int nameLen = bb.getShort(26) & 0xFFFF;
                        int extraLen = bb.getShort(28) & 0xFFFF;

                        boolean isEncrypted = (flags & 1) != 0;
                        if (isEncrypted) {
                            encCount++;
                        }

                        if (pkCount <= 3) {
                            if (muestras.length() > 0) muestras.append(" | ");
                            muestras.append("m=").append(method)
                                    .append(",f=").append(flags)
                                    .append(",cs=").append(compSize)
                                    .append(",nl=").append(nameLen);
                        }

                        long nameStart = pos + 30;
                        long dataStart = nameStart + nameLen + extraLen;
                        if (nameLen <= 0 || nameStart + nameLen > fileLen || dataStart > fileLen) {
                            pos += 4;
                            continue;
                        }

                        byte[] nameBytes = new byte[nameLen];
                        raf.seek(nameStart);
                        raf.readFully(nameBytes);
                        String entryName = new String(nameBytes, StandardCharsets.UTF_8).replace('\\', '/');

                        if (entryName.endsWith("/")) {
                            File dir = new File(outDir, entryName);
                            if (dir.getCanonicalPath().startsWith(outCanonical + File.separator)) {
                                dir.mkdirs();
                            }
                            pos = Math.max(pos + 4, dataStart);
                            continue;
                        }

                        long nextPk = fileLen;
                        long scanPos = dataStart;
                        boolean foundNext = false;
                        while (scanPos < fileLen && !foundNext) {
                            raf.seek(scanPos);
                            int toRead = (int) Math.min(window.length, fileLen - scanPos);
                            int r = raf.read(window, 0, toRead);
                            if (r <= 0) break;
                            for (int k = 0; k + 3 < r; k++) {
                                if (window[k] == 0x50 && window[k + 1] == 0x4B
                                        && (window[k + 2] == 0x03 || window[k + 2] == 0x01 || window[k + 2] == 0x05)) {
                                    nextPk = scanPos + k;
                                    foundNext = true;
                                    break;
                                }
                            }
                            if (!foundNext) {
                                scanPos += Math.max(1, r - 3);
                            }
                        }

                        long availLen = Math.max(0, nextPk - dataStart);
                        long cLen = (compSize > 0 && dataStart + compSize <= nextPk) ? compSize : availLen;

                        if (availLen > 0 && dataStart + availLen <= fileLen) {
                            String safeName = entryName.isEmpty()
                                    ? ("rescatado_" + (rescatados + 1) + ".bin")
                                    : entryName;
                            File outFile = new File(outDir, safeName);
                            if (outFile.getCanonicalPath().startsWith(outCanonical + File.separator)) {
                                File parent = outFile.getParentFile();
                                if (parent != null && !parent.exists()) {
                                    parent.mkdirs();
                                }
                                boolean wrote = false;

                                if (isEncrypted) {
                                    long endEnc = dataStart + availLen;
                                    if (endEnc >= 16) {
                                        raf.seek(endEnc - 16);
                                        if (raf.read() == 0x50 && raf.read() == 0x4B
                                                && raf.read() == 0x07 && raf.read() == 0x08) {
                                            endEnc -= 16;
                                        }
                                    }
                                    long encLen = Math.max(0, endEnc - dataStart);
                                    if (encLen >= 12 && encLen <= 25L * 1024L * 1024L) {
                                        byte[] encBuf = new byte[(int) encLen];
                                        raf.seek(dataStart);
                                        raf.readFully(encBuf);

                                        byte[] encHeader12 = new byte[12];
                                        System.arraycopy(encBuf, 0, encHeader12, 0, 12);

                                        int checkCrc = (int) ((crc32 >>> 24) & 0xFFL);
                                        int checkTime = (modTime >>> 8) & 0xFF;

                                        String pinToUse = foundPin;
                                        if (pinToUse == null) {
                                            pinToUse = findValidPin0000to9999(encBuf, method, checkCrc, checkTime, tvStatus);
                                        }

                                        if (pinToUse != null) {
                                            byte[] decrypted = decryptZipCryptoBytes(encBuf, 0, encBuf.length, pinToUse);
                                            if (method == 0 && decrypted.length > 0) {
                                                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                                                    fos.write(decrypted);
                                                }
                                                wrote = outFile.length() > 0;
                                            } else if (method == 8 && decrypted.length > 0) {
                                                byte[] inflated = tryInflateStrict(decrypted);
                                                if (inflated != null && inflated.length > 0) {
                                                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                                                        fos.write(inflated);
                                                    }
                                                    wrote = outFile.length() > 0;
                                                }
                                            }
                                            if (wrote) {
                                                foundPin = pinToUse;
                                                crakedCount++;
                                            }
                                        }
                                    }
                                } else if (method == 0) {
                                    long endRaw = dataStart + availLen;
                                    if (endRaw >= 16) {
                                        raf.seek(endRaw - 16);
                                        if (raf.read() == 0x50 && raf.read() == 0x4B
                                                && raf.read() == 0x07 && raf.read() == 0x08) {
                                            endRaw -= 16;
                                        }
                                    }
                                    long rawLen = Math.max(0, endRaw - dataStart);
                                    if (rawLen > 0) {
                                        raf.seek(dataStart);
                                        try (FileOutputStream fos = new FileOutputStream(outFile)) {
                                            long rem = rawLen;
                                            while (rem > 0) {
                                                int chunk = (int) Math.min(window.length, rem);
                                                int r = raf.read(window, 0, chunk);
                                                if (r <= 0) break;
                                                fos.write(window, 0, r);
                                                rem -= r;
                                            }
                                        }
                                        wrote = outFile.length() > 0;
                                    }
                                } else if (method == 8 && cLen > 0) {
                                    Inflater inflater = new Inflater(true);
                                    byte[] outBuf = new byte[8192];
                                    long rem = cLen;
                                    raf.seek(dataStart);
                                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                                        while (rem > 0 && !inflater.finished()) {
                                            if (inflater.needsInput()) {
                                                int chunk = (int) Math.min(window.length, rem);
                                                int r = raf.read(window, 0, chunk);
                                                if (r <= 0) break;
                                                inflater.setInput(window, 0, r);
                                                rem -= r;
                                            }
                                            int count = inflater.inflate(outBuf);
                                            if (count > 0) {
                                                fos.write(outBuf, 0, count);
                                                wrote = true;
                                            } else if (inflater.needsDictionary()) {
                                                break;
                                            }
                                        }
                                    } catch (Exception ignored) {
                                    } finally {
                                        inflater.end();
                                    }
                                }

                                if (wrote) {
                                    rescatados++;
                                } else if (outFile.exists() && outFile.length() == 0) {
                                    outFile.delete();
                                }
                            }
                            pos = Math.max(dataStart + 1, nextPk);
                            continue;
                        }
                    }
                    pos++;
                }
                diag.append("len=").append(fileLen)
                        .append(",pk=").append(pkCount)
                        .append(",res=").append(rescatados)
                        .append(",enc=").append(encCount)
                        .append(",crk=").append(crakedCount);
                if (foundPin != null) {
                    diag.append(",pin=").append(foundPin);
                    try {
                        File pinFile = new File(outDir, "contrasena.txt");
                        try (FileOutputStream pFos = new FileOutputStream(pinFile)) {
                            pFos.write(("Contraseña: " + foundPin + "\n").getBytes(StandardCharsets.UTF_8));
                        }
                    } catch (Exception ignored) {
                    }
                }
                if (muestras.length() > 0) {
                    diag.append(" [").append(muestras).append("]");
                }
            }
        } catch (Throwable t) {
            diag.append(t.getClass().getSimpleName()).append(": ").append(t.getMessage());
        } finally {
            if (tempZip != null && tempZip.exists()) {
                tempZip.delete();
            }
        }
        return rescatados;
    }
}

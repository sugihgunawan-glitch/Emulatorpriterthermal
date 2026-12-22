package com.emu.printer;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.*;
import android.graphics.*;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.*;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.common.BitMatrix;
import java.io.*;
import java.net.*;
import java.util.UUID;

public class MainActivity extends Activity {
    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private static final int KOLOM = 32;   // 58 mm = 32, 80 mm = 48
    private static final int TITIK = 384;  // 58 mm = 384, 80 mm = 576

    private TextView status;
    private LinearLayout kertas;
    private ScrollView scroll;
    private BluetoothServerSocket bt;
    private ServerSocket tcp;
    private int lebarKertas;
    private float hurufDasar;

    // keadaan printer
    private final StringBuilder baris = new StringBuilder();
    private int rata, lebarHuruf = 1, tinggiHuruf = 1, kolomTerpakai;
    private int tinggiBarcode = 162, modulBarcode = 3, teksBarcode;
    private boolean tebal;
    private String isiQr = "";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        lebarKertas = getResources().getDisplayMetrics().widthPixels - 64;
        Paint p = new Paint();
        p.setTypeface(Typeface.MONOSPACE);
        p.setTextSize(100);
        StringBuilder contoh = new StringBuilder();
        for (int i = 0; i < KOLOM; i++) contoh.append('0');
        hurufDasar = 98 * lebarKertas / p.measureText(contoh.toString());

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(Color.LTGRAY);
        status = new TextView(this);
        status.setTextColor(Color.BLACK);
        Button hapus = new Button(this);
        hapus.setText("Bersihkan");
        kertas = new LinearLayout(this);
        kertas.setOrientation(LinearLayout.VERTICAL);
        kertas.setBackgroundColor(Color.WHITE);
        kertas.setPadding(16, 32, 16, 32);
        hapus.setOnClickListener(v -> kertas.removeAllViews());
        scroll = new ScrollView(this);
        LinearLayout tengah = new LinearLayout(this);
        tengah.setGravity(Gravity.CENTER_HORIZONTAL);
        tengah.addView(kertas, new LinearLayout.LayoutParams(lebarKertas + 32, -2));
        scroll.addView(tengah);
        root.addView(status);
        root.addView(hapus);
        root.addView(scroll);
        setContentView(root);

        new Thread(this::serverTcp).start();
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != 0) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 1);
        } else {
            new Thread(this::serverBluetooth).start();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] hasil) {
        if (hasil.length > 0 && hasil[0] == 0) new Thread(this::serverBluetooth).start();
        else info("Izin Bluetooth ditolak");
    }

    private void info(String s) { runOnUiThread(() -> status.setText(s)); }

    // Cetak satu baris teks ke kertas
    private void barisBaru() {
        final String s = baris.toString();
        final int r = rata, w = lebarHuruf, h = tinggiHuruf;
        final boolean t = tebal;
        baris.setLength(0);
        kolomTerpakai = 0;
        runOnUiThread(() -> {
            TextView v = new TextView(this);
            v.setTypeface(Typeface.MONOSPACE, t ? Typeface.BOLD : Typeface.NORMAL);
            v.setTextSize(TypedValue.COMPLEX_UNIT_PX, hurufDasar * h);
            v.setTextScaleX((float) w / h);
            v.setTextColor(Color.BLACK);
            v.setIncludeFontPadding(false);
            v.setGravity(r == 1 ? Gravity.CENTER_HORIZONTAL : r == 2 ? Gravity.RIGHT : Gravity.LEFT);
            v.setText(s);
            kertas.addView(v, new LinearLayout.LayoutParams(-1, -2));
            scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
        });
    }

    private void huruf(char c) {
        if (kolomTerpakai + lebarHuruf > KOLOM) barisBaru(); // sama seperti printer asli
        baris.append(c);
        kolomTerpakai += lebarHuruf;
    }

    private void selesaikanBaris() {
        if (baris.length() > 0) barisBaru();
    }

    private void gambar(Bitmap bmp) {
        selesaikanBaris();
        final int r = rata;
        runOnUiThread(() -> {
            ImageView v = new ImageView(this);
            v.setImageBitmap(bmp);
            v.setScaleType(ImageView.ScaleType.FIT_XY);
            int lebar = Math.max(1, Math.min(lebarKertas, lebarKertas * bmp.getWidth() / TITIK));
            int tinggi = Math.max(1, lebar * bmp.getHeight() / bmp.getWidth());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(lebar, tinggi);
            lp.gravity = r == 1 ? Gravity.CENTER_HORIZONTAL : r == 2 ? Gravity.RIGHT : Gravity.LEFT;
            kertas.addView(v, lp);
            scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
        });
    }

    private void serverBluetooth() {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null || !a.isEnabled()) {
                info("Nyalakan Bluetooth, lalu buka ulang aplikasi");
                return;
            }
            bt = a.listenUsingRfcommWithServiceRecord("Printer", SPP);
            info("Siap. Pilih \"" + a.getName() + "\" di aplikasi kasir");
            while (true) {
                try (BluetoothSocket s = bt.accept()) {
                    info("Bluetooth tersambung");
                    layani(s.getInputStream(), s.getOutputStream());
                } catch (IOException e) {
                    if (isDestroyed()) return;
                    Thread.sleep(500);
                }
            }
        } catch (Exception e) {
            info("Bluetooth gagal: " + e.getMessage());
        }
    }

    private void serverTcp() {
        try {
            tcp = new ServerSocket(9100);
            while (true) {
                try (Socket s = tcp.accept()) {
                    info("Wi-Fi tersambung");
                    layani(s.getInputStream(), s.getOutputStream());
                } catch (IOException e) {
                    if (tcp.isClosed()) return;
                }
            }
        } catch (IOException e) {
            info("Port 9100 gagal dibuka");
        }
    }

    private void layani(InputStream masuk, OutputStream keluar) {
        try {
            baca(new BufferedInputStream(masuk), keluar);
        } catch (IOException e) {
            // koneksi ditutup oleh pengirim
        } catch (RuntimeException e) {
            info("Error baca: " + e);
            return;
        } finally {
            selesaikanBaris();
        }
        info("Selesai. Menunggu cetakan berikutnya");
    }

    private static int u(InputStream in) throws IOException {
        int c = in.read();
        if (c < 0) throw new EOFException();
        return c;
    }

    private static int dua(InputStream in) throws IOException {
        return u(in) + 256 * u(in);
    }

    private static void lewati(InputStream in, int n) throws IOException {
        while (n-- > 0) u(in);
    }

    private void reset() {
        rata = 0;
        lebarHuruf = tinggiHuruf = 1;
        tebal = false;
        tinggiBarcode = 162;
        modulBarcode = 3;
        teksBarcode = 0;
    }

    // Gambar per baris (GS v 0)
    private void raster(InputStream in) throws IOException {
        lewati(in, 2);
        int w = dua(in), h = dua(in);
        if (w < 1 || h < 1 || w > 256 || h > 4096) {
            lewati(in, w * h);
            return;
        }
        Bitmap bmp = Bitmap.createBitmap(w * 8, h, Bitmap.Config.RGB_565);
        bmp.eraseColor(Color.WHITE);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int v = u(in);
                for (int i = 0; i < 8; i++)
                    if ((v & (0x80 >> i)) != 0) bmp.setPixel(x * 8 + i, y, Color.BLACK);
            }
        gambar(bmp);
    }

    // Gambar per kolom (ESC *)
    private void kolom(InputStream in) throws IOException {
        int m = u(in), w = dua(in);
        int n = m >= 32 ? 3 : 1;
        if (w < 1 || w > 2048) {
            lewati(in, w * n);
            return;
        }
        Bitmap bmp = Bitmap.createBitmap(w, n * 8, Bitmap.Config.RGB_565);
        bmp.eraseColor(Color.WHITE);
        for (int x = 0; x < w; x++)
            for (int k = 0; k < n; k++) {
                int v = u(in);
                for (int i = 0; i < 8; i++)
                    if ((v & (0x80 >> i)) != 0) bmp.setPixel(x, k * 8 + i, Color.BLACK);
            }
        gambar(bmp);
    }

    private void teksTengah(String s) {
        selesaikanBaris();
        for (char c : s.toCharArray()) huruf(c);
        selesaikanBaris();
    }

    private void barcode(InputStream in) throws IOException {
        int m = u(in);
        StringBuilder s = new StringBuilder();
        if (m <= 6) {
            int c;
            while ((c = u(in)) != 0) s.append((char) c);
        } else {
            for (int n = u(in); n > 0; n--) s.append((char) u(in));
        }
        String isi = s.toString();
        if (m == 73) { // CODE128: buang penanda {A {B {C
            StringBuilder r = new StringBuilder();
            boolean modeC = false;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '{' && i + 1 < s.length()) {
                    char k = s.charAt(++i);
                    if (k >= 'A' && k <= 'C') modeC = k == 'C';
                    else if (k == '{') r.append('{');
                } else if (modeC) r.append(String.format("%02d", (int) c));
                else r.append(c);
            }
            isi = r.toString();
        }
        String[] jenis = {"UPC_A", "UPC_E", "EAN_13", "EAN_8", "CODE_39",
                "ITF", "CODABAR", "CODE_93", "CODE_128"};
        try {
            BitMatrix x = new MultiFormatWriter()
                    .encode(isi, BarcodeFormat.valueOf(jenis[m <= 6 ? m : m - 65]), 0, 1);
            Bitmap bmp = matriks(x);
            int lebar = Math.min(TITIK, bmp.getWidth() * modulBarcode);
            if ((teksBarcode & 1) != 0) teksTengah(isi);
            gambar(Bitmap.createScaledBitmap(bmp, lebar, Math.max(1, tinggiBarcode), false));
            if ((teksBarcode & 2) != 0) teksTengah(isi);
        } catch (Exception e) {
            info("Barcode tidak valid: " + isi);
        }
    }

    private static Bitmap matriks(BitMatrix x) {
        Bitmap bmp = Bitmap.createBitmap(x.getWidth(), x.getHeight(), Bitmap.Config.RGB_565);
        for (int i = 0; i < x.getWidth(); i++)
            for (int j = 0; j < x.getHeight(); j++)
                bmp.setPixel(i, j, x.get(i, j) ? Color.BLACK : Color.WHITE);
        return bmp;
    }

    // Perintah GS ( : QR code
    private void qr(InputStream in) throws IOException {
        int jenis = u(in), n = dua(in);
        byte[] d = new byte[n];
        for (int i = 0; i < n; i++) d[i] = (byte) u(in);
        if (jenis != 'k' || n < 3 || d[0] != 49) return;
        if (d[1] == 80) isiQr = new String(d, 3, n - 3, "UTF-8");
        if (d[1] == 81) {
            try {
                gambar(matriks(new MultiFormatWriter()
                        .encode(isiQr, BarcodeFormat.QR_CODE, 200, 200)));
            } catch (Exception e) {
                info("QR tidak valid");
            }
        }
    }

    // Pembaca ESC/POS sederhana
    private void baca(InputStream in, OutputStream out) throws IOException {
        int c;
        boolean habisGambar = false;
        while ((c = in.read()) >= 0) {
            if (c == 10) {
                if (!habisGambar || baris.length() > 0) barisBaru();
                habisGambar = false;
            } else if (c >= 32) {
                huruf((char) c);
            } else if (c == 9) {
                do huruf(' '); while (kolomTerpakai % 8 != 0 && kolomTerpakai < KOLOM);
            } else if (c == 16) { // status printer
                if (u(in) == 4) { u(in); out.write(0x12); out.flush(); }
            } else if (c == 28) {
                int k = u(in);
                if (k != '.' && k != '&') u(in);
            } else if (c == 27) {
                int k = u(in);
                if (k == '@') reset();
                else if (k == '2') continue;
                else if (k == 'p') lewati(in, 3);
                else if (k == '$' || k == '\\') lewati(in, 2);
                else if (k == '*') { kolom(in); habisGambar = true; }
                else {
                    int v = u(in);
                    if (k == 'a') rata = v % 48;
                    else if (k == 'E') tebal = (v & 1) != 0;
                    else if (k == '!') {
                        tebal = (v & 8) != 0;
                        tinggiHuruf = (v & 16) != 0 ? 2 : 1;
                        lebarHuruf = (v & 32) != 0 ? 2 : 1;
                    } else if (k == 'J') selesaikanBaris();
                    else if (k == 'd') {
                        if (baris.length() > 0) { barisBaru(); v--; }
                        while (v-- > 0) barisBaru();
                    }
                }
            } else if (c == 29) {
                int k = u(in);
                if (k == 'V') { // potong kertas: tidak mencetak apa pun
                    int m = u(in);
                    if (m == 65 || m == 66) u(in);
                } else if (k == 'v') raster(in);
                else if (k == '(') qr(in);
                else if (k == 'k') barcode(in);
                else if (k == 'L' || k == 'W') lewati(in, 2);
                else {
                    int v = u(in);
                    if (k == '!') {
                        lebarHuruf = (v >> 4 & 7) + 1;
                        tinggiHuruf = (v & 7) + 1;
                    } else if (k == 'h') tinggiBarcode = v;
                    else if (k == 'w') modulBarcode = v;
                    else if (k == 'H') teksBarcode = v % 48;
                }
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try { if (bt != null) bt.close(); if (tcp != null) tcp.close(); } catch (IOException ignored) { }
    }
}

package com.emu.printer;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.*;
import android.graphics.*;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.UUID;

public class MainActivity extends Activity {
    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private TextView status, teks;
    private LinearLayout kertas;
    private ScrollView scroll;
    private BluetoothServerSocket bt;
    private ServerSocket tcp;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        status = new TextView(this);
        Button hapus = new Button(this);
        hapus.setText("Bersihkan");
        kertas = new LinearLayout(this);
        kertas.setOrientation(LinearLayout.VERTICAL);
        kertas.setBackgroundColor(Color.WHITE);
        kertas.setPadding(16, 16, 16, 16);
        hapus.setOnClickListener(v -> { kertas.removeAllViews(); teks = null; });
        scroll = new ScrollView(this);
        scroll.addView(kertas);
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

    private void cetak(String s) {
        runOnUiThread(() -> {
            if (teks == null) {
                teks = new TextView(this);
                teks.setTypeface(Typeface.MONOSPACE);
                teks.setTextSize(14);
                teks.setTextColor(Color.BLACK);
                kertas.addView(teks);
            }
            teks.append(s);
            scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
        });
    }

    private void gambar(Bitmap bmp) {
        runOnUiThread(() -> {
            ImageView v = new ImageView(this);
            v.setImageBitmap(bmp);
            v.setAdjustViewBounds(true);
            v.setScaleType(ImageView.ScaleType.FIT_XY);
            int penuh = kertas.getWidth() - 32;
            int lebar = Math.max(1, Math.min(penuh, penuh * bmp.getWidth() / 384));
            int tinggi = Math.max(1, lebar * bmp.getHeight() / bmp.getWidth());
            kertas.addView(v, new LinearLayout.LayoutParams(lebar, tinggi));
            teks = null;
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
            cetak("[Port 9100 gagal dibuka]\n");
        }
    }

    // Baca data sambil mencatat semua byte yang masuk
    private void layani(InputStream masuk, OutputStream keluar) {
        final ByteArrayOutputStream data = new ByteArrayOutputStream();
        InputStream rekam = new FilterInputStream(masuk) {
            @Override
            public int read(byte[] b, int o, int n) throws IOException {
                int r = super.read(b, o, n);
                if (r > 0) {
                    data.write(b, o, r);
                    info("Menerima data: " + data.size() + " byte");
                }
                return r;
            }
        };
        try {
            baca(rekam, keluar);
        } catch (IOException e) {
            // koneksi ditutup oleh pengirim
        } catch (RuntimeException e) {
            cetak("\n[Error baca: " + e + "]\n");
        } finally {
            byte[] d = data.toByteArray();
            StringBuilder h = new StringBuilder("\n[Diterima " + d.length + " byte]\n");
            for (int i = 0; i < d.length && i < 200; i++) h.append(String.format("%02X ", d[i]));
            cetak(h + "\n");
            info("Koneksi selesai, " + d.length + " byte. Menunggu lagi");
        }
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

    // Gambar per baris (GS v 0)
    private void raster(InputStream in) throws IOException {
        lewati(in, 2);
        int w = dua(in), h = dua(in);
        if (w < 1 || h < 1 || w > 256 || h > 4096) {
            lewati(in, w * h);
            cetak("[gambar tidak didukung]\n");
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

    // Pembaca ESC/POS sederhana
    private void baca(InputStream raw, OutputStream out) throws IOException {
        InputStream in = new BufferedInputStream(raw);
        int c;
        while ((c = in.read()) >= 0) {
            if (c == 10) cetak("\n");
            else if (c >= 32) cetak(new String(new byte[]{(byte) c}, "ISO-8859-1"));
            else if (c == 16) { // status printer
                if (u(in) == 4) { u(in); out.write(0x12); out.flush(); }
            } else if (c == 27) {
                int k = u(in);
                if (k == '@' || k == '2') continue;
                if (k == 'p') lewati(in, 3);
                else if (k == '$' || k == '\\') lewati(in, 2);
                else if (k == 'd') for (int n = u(in); n > 0; n--) cetak("\n");
                else if (k == '*') kolom(in);
                else lewati(in, 1);
            } else if (c == 29) {
                int k = u(in);
                if (k == 'V') {
                    int m = u(in);
                    if (m == 65 || m == 66) u(in);
                    cetak("\n- - - - - potong - - - - -\n");
                } else if (k == 'v') {
                    raster(in);
                } else if (k == '(') {
                    u(in);
                    lewati(in, dua(in));
                } else if (k == 'k') {
                    if (u(in) <= 6) while (u(in) != 0) { }
                    else lewati(in, u(in));
                    cetak("[barcode]\n");
                } else lewati(in, k == 'L' || k == 'W' ? 2 : 1);
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try { if (bt != null) bt.close(); if (tcp != null) tcp.close(); } catch (IOException ignored) { }
    }
}

package com.emu.printer;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.UUID;

public class MainActivity extends Activity {
    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private TextView status, kertas;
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
        kertas = new TextView(this);
        kertas.setTypeface(Typeface.MONOSPACE);
        kertas.setTextSize(14);
        kertas.setTextColor(Color.BLACK);
        kertas.setBackgroundColor(Color.WHITE);
        kertas.setPadding(16, 16, 16, 16);
        hapus.setOnClickListener(v -> kertas.setText(""));
        ScrollView scroll = new ScrollView(this);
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

    private void cetak(String s) { runOnUiThread(() -> kertas.append(s)); }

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
                    baca(s.getInputStream(), s.getOutputStream());
                } catch (IOException e) {
                    if (isDestroyed()) return;
                    info("Koneksi selesai, menunggu lagi");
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
                    baca(s.getInputStream(), s.getOutputStream());
                } catch (IOException e) {
                    if (tcp.isClosed()) return;
                }
            }
        } catch (IOException e) {
            cetak("[Port 9100 gagal dibuka]\n");
        }
    }

    private static int u(InputStream in) throws IOException {
        int c = in.read();
        if (c < 0) throw new EOFException();
        return c;
    }

    private static void lewati(InputStream in, int n) throws IOException {
        while (n-- > 0) u(in);
    }

    // Pembaca ESC/POS sederhana: tampilkan teks, lewati perintah
    private void baca(InputStream raw, OutputStream out) throws IOException {
        InputStream in = new BufferedInputStream(raw);
        int c;
        while ((c = in.read()) >= 0) {
            if (c == 10) cetak("\n");
            else if (c >= 32) cetak(new String(new byte[]{(byte) c}, "ISO-8859-1"));
            else if (c == 16) { // status printer
                if (u(in) == 4) { u(in); out.write(0x12); }
            } else if (c == 27) {
                int k = u(in);
                if (k == '@' || k == '2') continue;
                if (k == 'p') lewati(in, 3);
                else if (k == '$' || k == '\\') lewati(in, 2);
                else if (k == 'd') for (int n = u(in); n > 0; n--) cetak("\n");
                else if (k == '*') {
                    int m = u(in), w = u(in) + 256 * u(in);
                    lewati(in, w * (m >= 32 ? 3 : 1));
                    cetak("[gambar]");
                } else lewati(in, 1);
            } else if (c == 29) {
                int k = u(in);
                if (k == 'V') {
                    int m = u(in);
                    if (m == 65 || m == 66) u(in);
                    cetak("\n- - - - - potong - - - - -\n");
                } else if (k == 'v') {
                    lewati(in, 2);
                    int w = u(in) + 256 * u(in), h = u(in) + 256 * u(in);
                    lewati(in, w * h);
                    cetak("[gambar/logo]\n");
                } else if (k == '(') {
                    u(in);
                    lewati(in, u(in) + 256 * u(in));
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

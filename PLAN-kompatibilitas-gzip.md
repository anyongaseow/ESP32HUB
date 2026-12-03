# Rencana: ESP32Hub tahan terhadap halaman gzip dan redirect

## Latar belakang

Firmware Claybath Density sekarang mengirim halaman utama dalam bentuk gzip (124 KB → 27 KB) supaya
cepat dimuat lewat hotspot ESP32. Agar ESP32Hub tetap bisa membacanya, firmware saat ini menyimpan
halaman **dua kali** di LittleFS (biasa + gzip) dan mengirim versi biasa ke ESP32Hub, karena aplikasi
meminta `Accept-Encoding: identity`.

Kalau ESP32Hub bisa membaca gzip sendiri, firmware cukup menyimpan versi gzip saja.
Hasilnya **±125 KB LittleFS kembali dipakai untuk data CSV** (sekitar 2.700 baris pengukuran).

Selain itu, ESP32Hub saat ini gagal total bila sebuah firmware menjawab `/list` dengan redirect atau
halaman HTML, bukan 404. Itu yang terjadi pada versi firmware sebelumnya. Perubahan di bawah
membuat aplikasi tahan terhadap kedua kasus, untuk firmware apa pun.

## Perubahan di ESP32Hub

### 1. `EspLink.java`: baca teks gzip secara otomatis

`getText()` membaca halaman dan daftar file. Ubah agar memeriksa isi jawaban: bila diawali tanda gzip
(`0x1F 0x8B`), dekompres dulu. Pemeriksaan dari isi, bukan dari header, karena ada firmware yang
mengirim gzip tanpa header `Content-Encoding` yang benar.

```java
import java.util.zip.GZIPInputStream;
import java.io.ByteArrayInputStream;

static String readText(InputStream in) throws IOException {
    byte[] raw;
    try (InputStream s = in) {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        for (int r; (r = s.read(buf)) > 0; ) bo.write(buf, 0, r);
        raw = bo.toByteArray();
    }
    if (raw.length >= 2 && (raw[0] & 0xFF) == 0x1F && (raw[1] & 0xFF) == 0x8B) {
        return readAll(new GZIPInputStream(new ByteArrayInputStream(raw)));
    }
    return new String(raw, StandardCharsets.UTF_8);
}
```

Di `getText()`, ganti `return readAll(h.getInputStream());` menjadi `return readText(h.getInputStream());`.

Untuk `getText()` saja, izinkan gzip agar halaman yang diunduh lebih kecil:

```java
HttpURLConnection h = http(path);
h.setRequestProperty("Accept-Encoding", "gzip");
```

Biarkan `http()` tetap mengirim `Accept-Encoding: identity` untuk **unduhan file**
(`Downloader.downloadFile`): progres unduhan memakai `Content-Length`, yang hanya benar bila isi tidak
dikompres.

### 2. `EspLink.java`: jangan ikuti redirect diam-diam

Di `getText()`, tambahkan `h.setInstanceFollowRedirects(false);` sebelum `getResponseCode()`.
Kode 3xx sekarang jatuh ke `throw new HttpError(code)`, sehingga redirect diperlakukan sama seperti
"alamat tidak ada".

### 3. `Downloader.java` → `list()`: fallback juga untuk jawaban yang bukan daftar file

```java
try {
    j.files = parseList(link.getText("/list"));  // firmware EspHub
} catch (EspLink.HttpError e) {
    if (e.code != 404 && e.code != 405 && (e.code < 300 || e.code >= 400)) throw e;
    j.files = listFromPage(j);
} catch (InvalidListException e) {
    // /list dijawab, tapi isinya bukan JSON daftar file (mis. halaman HTML)
    j.files = listFromPage(j);
}
```

Di `parseList()`, ganti `throw new IOException("Daftar file dari ESP tidak valid …")` dengan
`throw new InvalidListException()`, lalu buat kelas kecil di `Downloader`:

```java
static final class InvalidListException extends IOException {
    InvalidListException() { super("Daftar file dari ESP tidak valid (firmware bukan EspHub?)"); }
}
```

Pesan error untuk pengguna tetap sama bila halaman utama juga tidak berisi file.

### 4. Tidak perlu diubah

- `BrowserActivity` (Buka web): WebView sudah menerima gzip sendiri.
- `probe()` dan `downloadFile()`: tetap `identity`.
- `MapActivity` (`/gps`) dan `SettingsScreen` (`/config`): tidak terpengaruh.

## Cara uji

Uji dengan tiga jenis ESP, dan pastikan **Buka**, **Unduh semua**, dan **Buka web** berhasil di semua:

| ESP | Yang diuji |
|---|---|
| Firmware EspHub | `/list` JSON, tidak ada regresi |
| Claybath Density (versi saat ini) | `/list` JSON + halaman biasa/gzip |
| Firmware lain tanpa `/list` (mis. Aspol, TDS) | fallback ke halaman utama tetap jalan |

Tambahan, untuk bukti pembacaan gzip: buka halaman lewat `getText("/")` pada Claybath Density yang
dipaksa mengirim gzip (langkah firmware di bawah), lalu pastikan teks HTML terbaca, bukan karakter acak.

## Setelah APK baru terpasang di semua HP: sederhanakan firmware Claybath Density

Lakukan **hanya** setelah semua HP operator memakai APK baru. APK lama akan gagal membaca halaman gzip.

1. `tools/build_webdata.py`: hapus `shutil.copy2(path, dst)` untuk file `.html/.css/.js`, sehingga hanya
   `index.html.gz` yang masuk filesystem.
2. `src/main.cpp`, handler `/`: kirim `/index.html.gz` tanpa memeriksa `Accept-Encoding`. Sisakan
   `/index.html` sebagai cadangan bila `.gz` tidak ada.
3. Upload Filesystem Image, lalu cek dari browser dan dari ESP32Hub.

Tetap pertahankan di firmware: jawaban **404** untuk alamat yang tidak dikenal, dan endpoint
`/list` + `/file`. Biayanya kecil, dan keduanya membuat Claybath Density terbaca sebagai ESP biasa di
ESP32Hub.

# Security Notes

## Prinsip

Muse Account Manager adalah pengelola profil lokal, bukan klien API Muse dan bukan alat otomasi login.

Aplikasi tidak:

- Menyimpan password Muse.
- Mengimpor cookie `hatch_sess` atau cookie sesi lain.
- Memanggil endpoint privat Muse untuk membaca quota, chat, atau status akun.
- Mengotomatisasi pendaftaran massal.
- Mengotomatisasi CAPTCHA, OTP, verifikasi email, atau verifikasi telepon.
- Merotasi akun untuk menghindari limit platform.

## Data lokal

SQLite menyimpan:

- Label akun dan nama tampilan.
- Email tersamar untuk tampilan daftar.
- Ciphertext email lengkap bila pengguna mengisinya.
- Ciphertext catatan akun bila pengguna mengisinya.
- Grup, status sesi lokal, waktu aktif, dan log aktivitas.
- Salt dan verifier vault untuk passphrase aplikasi.

Passphrase aplikasi tidak disimpan. Kunci enkripsi diturunkan dengan Argon2id dan hanya berada di memori selama vault terbuka. Field sensitif dienkripsi dengan AES-256-GCM.

File SQLite belum dienkripsi penuh dengan SQLCipher pada versi ini. Metadata non-sensitif seperti label akun masih dapat terlihat oleh orang yang memiliki akses file lokal.

## Sesi webview

Login dilakukan di `https://muse.ai` melalui webview resmi Muse. Sesi disimpan oleh engine webview:

- Windows/macOS: profile identifier Tauri.
- Linux: data directory WebKitGTK terpisah per akun.

Aplikasi tidak membaca cookie dari profil webview. Menghapus sesi akan menutup jendela akun dan menghapus profil webview terkait sesuai mekanisme platform.

## Batas status login

Tanpa API resmi, aplikasi tidak dapat membuktikan bahwa akun Muse tertentu sedang login. Status aktif berarti pengguna menekan tombol konfirmasi setelah login manual di jendela resmi. Cek koneksi hanya membuktikan `muse.ai` merespons dari perangkat.

## Rekomendasi penggunaan

- Gunakan passphrase aplikasi yang kuat.
- Gunakan akun pengujian selama pengembangan.
- Jangan membagikan folder profil webview atau file database.
- Hapus sesi dari Security Center bila perangkat akan dipakai orang lain.
- Ikuti ketentuan Muse/Meta mengenai kepemilikan dan penggunaan akun.

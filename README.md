<div align="center">

<img src="docs/img/banner.svg" alt="MIXJOS" width="100%"/>

# MIXJOS

### HP Android jadi mixer digital: mic, musik, dan efek dalam satu layar

![Platform](https://img.shields.io/badge/Platform-Android%208%2B-3DDC84?style=for-the-badge&labelColor=4B4B4B&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-3DDC84?style=for-the-badge&labelColor=4B4B4B&logo=kotlin&logoColor=white)
![Audio](https://img.shields.io/badge/Audio-C%2B%2B%20Native-3DDC84?style=for-the-badge&labelColor=4B4B4B&logo=cplusplus&logoColor=white)
![Build](https://img.shields.io/badge/Build-GitHub%20Actions-3DDC84?style=for-the-badge&labelColor=4B4B4B&logo=githubactions&logoColor=white)

[📦 Repo Skin](https://github.com/siapagatau/ALL-TYPE-SKIN-MIXJOS) · [📚 Dokumen Teknis](docs/TEKNIS.md) · [🧾 Riwayat Versi](CHECKPOINT.md)

</div>

---

## 📖 Daftar Isi

[Fitur](#-fitur) · [Kontrol](#-kontrol) · [Cara Kerja](#-cara-kerja) · [Build](#️-build-lewat-github-actions) · [Struktur](#-struktur-proyek) · [Dokumentasi](#-dokumentasi)

---

## ✨ Fitur

| | Fitur | Keterangan |
|---|---|---|
| 🎚️ | **Mode Mixer** | Channel MIC, YOUTUBE, AUDIO, dan MASTER dengan fader, knob, dan meter LED. |
| 🎬 | **Scene** | 3 susunan setelan dengan nama sendiri dan fade sampai 5 detik. |
| 🎨 | **Identitas channel** | Nama, keterangan, dan warna bisa diganti. |
| 🔒 | **Aman saat tampil** | Kunci fader, urungkan, dan ulangi. |
| 🎤 | **Olah mic** | Gate, EQ, kompresor, reverb, echo, dan ducking. |
| 🎛️ | **Efek suara** | EQ 31 band, parametrik, kompresor, FX Rack, dan Bersih Sound. |
| ▶️ | **YouTube** | Putar musik di dalam aplikasi sambil mengatur suaranya. |
| 🪟 | **Floating** | Mixer tetap terjangkau di atas aplikasi lain. |
| 🧩 | **Skin Engine** | Tampilan baru diunduh tanpa update APK. |

## 👆 Kontrol

| Gerakan | Hasil |
|---|---|
| Ketuk tombol efek | Nyala / mati |
| Tekan lama tombol efek | Buka setelan |
| Ketuk knob 2× | Nilai awal |
| Ketuk / tekan lama scene | Pakai / simpan |
| Ketuk pelat nama | Ubah identitas channel |
| SOLO | Hanya channel terpilih yang terdengar |

## 🧠 Cara Kerja

```mermaid
flowchart LR
    M[🎤 Mic] --> E[⚙️ Mesin C++] --> S[🔊 Speaker]
    Y[▶️ YouTube] --> W[🌐 Web Audio] --> S
    A[🎵 Aplikasi lain] --> X[🎛️ Efek global] --> S
    UI[📱 Kotlin + Compose] -->|JNI| E
    UI --> W
    UI --> X
```

## 🛠️ Build Lewat GitHub Actions

Tidak perlu Android Studio. Unggah proyek ke GitHub, buka tab **Actions**, lalu jalankan workflow.

| Workflow | Hasil |
|---|---|
| Build Debug APK | `apk-mixjos-debug` |

<details>
<summary>🧩 <b>Versi alat</b></summary>

JDK 17 · Gradle 9.3.1 · Kotlin 2.2.21 · SDK 36 · NDK 28.2.13676358 · CMake 3.22.1
</details>

<details>
<summary>🩹 <b>Build gagal: plugin "was not found"</b></summary>

Biasanya unduhan gagal sesaat. Pilih <b>Re-run all jobs</b>.
</details>

## 🧱 Struktur Proyek

```text
app/src/main/
├── java/com/kendang/realpads/   📱 layar, mixer, floating, YouTube
│   └── skin/                    🎨 skin engine
├── cpp/                         ⚙️ mesin mic
└── assets/                      📦 alamat repo skin
docs/                            📚 dokumentasi
.github/workflows/               🤖 build APK
```

## 📚 Dokumentasi

| Topik | Berkas |
|---|---|
| Teknis & audio | [TEKNIS](docs/TEKNIS.md) |
| Membuat skin | [mixer](PROMPT_SKIN_MIXER.md) · [equalizer](PROMPT_SKIN_EQUALIZER.md) · [kompresor](PROMPT_SKIN_KOMPRESOR.md) |

---

<div align="center">

**Dibuat untuk yang pegang mic dan jaga suara panggung 🎤**

</div>

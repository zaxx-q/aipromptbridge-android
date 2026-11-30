# Pemetaan Materi ke Kode (Fitur History)

Dokumen ini memetakan setiap poin checklist study club ke **file** dan **kelas/fungsi** di proyek AIPromptBridge, supaya mudah di-screenshot untuk slide. Semua fitur yang dipetakan adalah bagian dari fitur **History** (riwayat hasil Text Edit, Snip & Ask, dan chat tersimpan).

Catatan:
- Nomor baris sesuai versi kode saat dokumen ini dibuat. Jika file berubah, cari nama kelas/fungsinya.
- Path relatif terhadap root repositori. Singkatan: `core/` = `core/src/main/kotlin/com/aipromptbridge/core/`, `app/` = `app/src/main/kotlin/com/aipromptbridge/`, `res/` = `app/src/main/res/`.
- Aplikasi ini tetap Compose. Layar XML hanya **satu** (detail History), sengaja dibuat mudah dihapus (lihat `docs/DEVELOPMENT.md`, bagian 6).

---

## 1. Function, class, constructor, encapsulation, inheritance, polymorphism

File utama: `core/history/HistoryItem.kt`

| Konsep | Lokasi | Penjelasan singkat |
|---|---|---|
| **Class & inheritance** | `HistoryItem.kt:23` `sealed class HistoryItem`; `:78` `sealed class ActionResultItem : HistoryItem()`; `:88` `data class TextEditItem`; `:102` `data class SnipItem`; `:113` `data class ChatItem` | Satu induk (`HistoryItem`), tiga turunan konkret. `TextEditItem` dan `SnipItem` mewarisi lagi lewat `ActionResultItem` (pewarisan dua tingkat). |
| **Polymorphism (override)** | `HistoryItem.kt:25-39` anggota `abstract` (`id`, `kind`, `title`, `input`, `output`, `timestamp`, `isFavorite`); override di `:81-84` (`ActionResultItem`), `:92-98` (`TextEditItem`), `:106-109` (`SnipItem`), `:117-132` (`ChatItem`); `:42` `open val searchText` di-override di `:125`; `:44` `abstract fun withFavorite` di-override di `:98`, `:109`, `:132` | Layar hanya memakai tipe `HistoryItem`; setiap subclass menentukan sendiri arti `input`, `output`, `title`, dan teks pencarian. Contoh: `output` sebuah `ChatItem` adalah jawaban asisten terakhir, sedangkan `output` `TextEditItem` adalah hasil edit. Pemakaian polimorfik: `core/history/HistoryService.kt:43` `items()` dan `app/feature/history/HistoryListViewModel.kt` `rowOf(...)`. |
| **Encapsulation** | `HistoryItem.kt:79` `protected abstract val record` (hanya subclass yang melihat); `:114` `private val session` pada `ChatItem`; `:81-84` `final override` agar tidak bisa diubah lagi; `HistoryRepository.kt:63-65` (`InMemoryHistoryRepository`) field `private var` + `@Synchronized` | Data internal disembunyikan; dunia luar hanya melihat anggota yang dibuka. |
| **Constructor** | `core/history/HistoryPolicy.kt:11-18` konstruktor dengan nilai default dan validasi `init { require(...) }`; `HistoryItem.kt:141` factory `ChatItem.from(...)` (mengembalikan `null` jika bukan percakapan nyata); `core/history/HistoryService.kt:20` konstruktor dengan dependensi (`repository`, `sessions`, `policy`, `clock`, `zone`); `core/history/HistoryRecorder.kt:19` konstruktor dengan `scope`, `dispatcher`, `onError` | Primary constructor, parameter default, blok `init` untuk validasi, dan *injection* dependensi lewat konstruktor. |
| **Function** | `core/history/HistoryOrganizer.kt:29` `select`, `:40` `groupByDay`, `:49` `organize`, `:53` `countByKind`; `core/history/HistoryFormat.kt:16` `preview`, `:26` `rowTimestamp`, `:37` `dateTime`; `HistoryItem.kt:50` `matches(query)` | Fungsi murni (tanpa efek samping), mudah diuji. Tes: `core/src/test/kotlin/com/aipromptbridge/core/history/`. |

---

## 2. Collections (List / Set / Map)

| Jenis | Lokasi | Penjelasan |
|---|---|---|
| **List** | `core/history/HistoryService.kt:43` `items(): List<HistoryItem>`; `HistoryRepository.kt:11` `records(): List<HistoryRecord>` | Daftar entri riwayat, diurutkan terbaru dulu. |
| **Set** | `core/history/HistoryRepository.kt:14` `favorites(): Set<String>`; `:42` `trim(..., favorites: Set<String>, ...)` | Himpunan id favorit (`"record:12"`, `"chat:3"`); `in favorites` memeriksa keanggotaan, dan satu id tidak mungkin ganda. |
| **Map** | `core/history/HistoryOrganizer.kt:53` `countByKind(): Map<HistoryKind, Int>`; `app/feature/history/HistoryListViewModel.kt:50` `countsByKind: Map<HistoryKind, Int>`, `:53` `countFor(filter)` | Jumlah entri per jenis (Text / Snip / Chat) untuk angka di chip filter. |

---

## 3. Scope functions (let / apply / also / run / with)

| Fungsi | Lokasi | Penjelasan |
|---|---|---|
| `let` | `core/history/HistoryService.kt:59-65` (rantai `?.let { ... }?.let { ... }`) dan `:92-95` | Menjalankan langkah berikutnya hanya jika nilai sebelumnya tidak `null` (id valid -> record -> item). |
| `also` | `core/history/HistoryService.kt:79` `repository.add(...).also { refresh() }` | Efek samping (memberi tahu pengamat) tanpa mengubah nilai kembalian. |
| `run` | `core/storage/FileHistoryRepository.kt:39` `read().run { ... }` | Memakai isi file hasil `read()` sebagai receiver (`nextId`, `records`, `favorites`) dan mengembalikan record baru. |
| `apply` | `app/feature/history/HistoryDetailArgs.kt:27-28` `Intent(context, target).apply { putExtra(...) }` | Mengonfigurasi objek `Intent` lalu mengembalikannya. |
| `with` | `app/feature/history/xml/HistoryDetailActivity.kt:71` (`bindListeners`), `:88` (`render`), `:114` (`setFavoriteSilently`) | Mengakses banyak properti `binding` tanpa mengulang `binding.`. |

---

## 4. groupBy, filter, sortedByDescending, map (logika History)

File: `core/history/HistoryOrganizer.kt`

```text
select()     :29-34   .filter { query.filter.accepts(it.kind) }
                      .filter { !query.favoritesOnly || it.isFavorite }
                      .filter { it.matches(query.text) }
                      .sortedByDescending { it.timestamp }
groupByDay() :40-45   .groupBy { bucketOf(it.timestamp, today, zone) }     // Today / Yesterday / Earlier
                      .map { (bucket, inBucket) -> HistorySection(bucket, inBucket) }
                      .sortedBy { it.bucket }
countByKind():53-54   items.groupingBy { it.kind }.eachCount()
```

Pemakaian lain: `core/history/HistoryService.kt:43-51` (`mapNotNull`, `sortedByDescending`), `app/feature/history/HistoryListViewModel.kt:121-125` (`map` untuk mengubah `HistorySection` menjadi baris UI). Tes: `core/src/test/.../history/HistoryOrganizerTest.kt`.

---

## 5. UI XML dengan minimal 3 jenis View

Layar: **Detail History**. File: `res/layout/history_detail_activity.xml`.

| View | Baris | Fungsi di layar |
|---|---|---|
| `TextView` | `:30`, `:80`, `:86`, `:92`, `:128`, `:145`, `:168`, `:185` | Judul layar, aksi, nama tool, tanggal, label dan isi **Input** / **Output** (bisa dipilih/disalin). |
| `ImageView` | `:66` | Ubin kaca dengan ikon jenis entri (Text / Snip / Chat, tiap jenis punya warna sendiri), diganti dari kode lewat `iconFor(kind)`. |
| `CheckBox` | `:100` | **Favorite** (bintang). |
| `Button` | `:204` Copy, `:216` Share, `:229` Delete | Tiga aksi di bagian bawah. |
| `ImageButton` | `:22` | Tombol kembali. |
| `View` (dekoratif) | `:122`, `:136`, `:162`, `:176` | Titik warna dan garis tipis di label bagian *Input* / *Output*; tanpa id, tidak dipakai di kode. |

`EditText` tidak dipakai di layar XML karena memang tidak natural di sana (kolom pencarian ada di layar daftar yang memakai Compose).

---

## 6. Minimal 1 ViewGroup XML

File yang sama: `res/layout/history_detail_activity.xml`

| ViewGroup | Baris | Peran |
|---|---|---|
| `LinearLayout` (vertikal, root) | `:7` | Susunan utama: bilah atas, area gulir, bilah aksi. |
| `LinearLayout` (horizontal) | `:14`, `:60`, `:115`, `:155`, `:198` | Bilah atas; header ikon + teks; dua label bagian (titik warna + judul + garis); baris tiga tombol. |
| `ScrollView` | `:44` | Isi layar bisa digulir. |

`ConstraintLayout` **sengaja tidak dipakai**: itu library terpisah (`androidx.constraintlayout`) dan keputusan pemilik proyek adalah tidak menambah dependensi runtime baru. `LinearLayout` dan `ScrollView` adalah bagian dari platform Android.

---

## 7. Minimal 2 Activity berpindah lewat Intent

| Perpindahan | Lokasi |
|---|---|
| Settings -> **HistoryActivity** (Intent eksplisit) | `app/feature/settings/SettingsScreen.kt:364` `context.startActivity(Intent(context, HistoryActivity::class.java))` |
| **HistoryActivity** -> **HistoryDetailActivity** (Intent eksplisit + extra) | `app/feature/history/HistoryActivity.kt:53-55` `openDetail` -> `args.toIntent(this, HistoryDetailActivity::class.java)` |
| Deklarasi Activity | `app/src/main/AndroidManifest.xml:57` (`HistoryActivity`), `:63` (`HistoryDetailActivity`) |

`HistoryActivity` (`app/feature/history/HistoryActivity.kt:21`) menampilkan daftar dengan Compose; `HistoryDetailActivity` (`app/feature/history/xml/HistoryDetailActivity.kt:27`) menampilkan detail dengan XML.

---

## 8. Parcelable lewat Intent extra

File: `app/feature/history/HistoryDetailArgs.kt`

| Bagian | Baris |
|---|---|
| `@Parcelize data class HistoryDetailArgs(itemId, kind, title) : Parcelable` | `:18-19` |
| Mengirim: `toIntent(...)` memasukkan objek lewat `putExtra(EXTRA, this)` | `:27-28` |
| Menerima: `from(intent)` memakai `IntentCompat.getParcelableExtra(intent, EXTRA, HistoryDetailArgs::class.java)` | `:34-35` |
| Plugin Parcelize | `gradle/libs.versions.toml` (`kotlin-parcelize`), `build.gradle.kts` (root), `app/build.gradle.kts:10` |

Yang dikirim hanya id, jenis, dan judul (cukup untuk menggambar header segera). Teks lengkap dibaca dari repositori lewat `HistoryDetailViewModel`, supaya Intent tetap kecil.

---

## 9. Listener eksplisit

File: `app/feature/history/xml/HistoryDetailActivity.kt`

| Listener | Baris |
|---|---|
| `historyDetailBack.setOnClickListener { finish() }` | `:72` |
| `historyDetailFavorite.setOnCheckedChangeListener(onFavoriteToggled)` | `:73` (listener bernama dibuat di `:39-41`) |
| `historyDetailCopy.setOnClickListener { ... }` | `:74` |
| `historyDetailShare.setOnClickListener { ... }` | `:75` |
| `historyDetailDelete.setOnClickListener { ... }` | `:76` |
| `setOnCheckedChangeListener(null)` lalu dipasang kembali (menghindari "gema" saat status digambar ulang) | `:114-118` |
| Dialog konfirmasi hapus: `setPositiveButton`, `setNegativeButton`, `setOnCancelListener`, `setOnDismissListener` | `:127-134` |

---

## 10. View Binding

| Bagian | Lokasi |
|---|---|
| Mengaktifkan | `app/build.gradle.kts:89` `viewBinding = true` |
| Kelas hasil generate dari nama layout | `history_detail_activity.xml` -> `HistoryDetailActivityBinding` |
| Dipakai | `app/feature/history/xml/HistoryDetailActivity.kt:16` (import), `:36` (`lateinit var binding`), `:51` `HistoryDetailActivityBinding.inflate(layoutInflater)`, lalu `binding.historyDetailTitle`, dst. |

---

## Bonus: arsitektur yang mendukung semuanya

- **Logika di `:core`** (Kotlin murni, bisa diuji di JVM): `core/history/*`, `core/storage/FileHistoryRepository.kt`. Total 92 tes baru, hampir semuanya di `core/src/test/kotlin/com/aipromptbridge/core/history/` (satu lagi di `settings/SettingsTest.kt`).
- **Activity hanya binding + listener**: semua status dan logika ada di `app/feature/history/HistoryDetailViewModel.kt` (`StateFlow` `state`, `effects`, dan fungsi `onFavoriteChanged`, `onCopyClicked`, `onShareClicked`, `onDeleteClicked/Confirmed/Dismissed`). Karena itu layar XML mudah diganti Compose (checklist: `docs/DEVELOPMENT.md`, bagian 6).
- **Layar daftar (Compose)**: `app/feature/history/HistoryScreen.kt` (`HistoryContent` `:73`, `SearchField` `:146`, `FilterRow` `:170`, `HistoryRow` `:219`), state di `HistoryListViewModel.kt`.

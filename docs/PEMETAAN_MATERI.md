# Pemetaan Materi ke Kode (Fitur History)

Dokumen ini memetakan setiap poin checklist study club ke **file** dan **kelas/fungsi** di proyek AIPromptBridge, supaya mudah di-screenshot untuk slide. Semua fitur yang dipetakan adalah bagian dari fitur **History** (riwayat hasil Text Edit, Snip & Ask, dan chat tersimpan).

Catatan:
- Nomor baris sesuai versi kode saat dokumen ini dibuat. Jika file berubah, cari nama kelas/fungsinya.
- Path relatif terhadap root repositori. Singkatan: `core/` = `core/src/main/kotlin/com/aipromptbridge/core/`, `app/` = `app/src/main/kotlin/com/aipromptbridge/`, `res/` = `app/src/main/res/`.
- Seluruh UI aplikasi sekarang **Jetpack Compose**. Layar XML + View Binding (detail History) sudah dihapus, jadi butir 5, 6, 9 dan 10 di bawah **tidak lagi punya kode pendukung** dan ditandai begitu. Jika slide masih membutuhkan butir XML, ambil dari rilis 1.2.0 (riwayat git), di mana layar itu masih ada.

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
| `with` | `app/feature/snip/RegionSelector.kt:112-113`, `:199-200` `with(density) { 24.dp.toPx() }` (di luar fitur History) | Memakai `density` sebagai receiver supaya `dp.toPx()` bisa dipanggil. Pemakaian `with(binding)` di layar XML sudah ikut terhapus. |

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

## 5. UI XML dengan minimal 3 jenis View  (tidak berlaku lagi)

Layar detail History dulu XML (`res/layout/history_detail_activity.xml`: `TextView`, `ImageView`, `CheckBox`, `Button`, `ImageButton`). File itu dan semua resource `history_detail_*` sudah dihapus. Layar yang sama sekarang Compose: `app/feature/history/HistoryDetailScreen.kt` (`HistoryDetailContent`). Padanan di Compose: `Text`, `Icon` (di `IconChip`), `ChoiceChip` (Favorite), `PrimaryButton` / `SecondaryButton` (Copy, Share, Delete, Continue chat), `GlassIconButton` (Kembali, di `AipbTopBar`).

---

## 6. Minimal 1 ViewGroup XML  (tidak berlaku lagi)

`LinearLayout` dan `ScrollView` ikut terhapus bersama layout XML-nya. Padanan di Compose: `Column` (susunan utama dan bilah aksi), `Row` (header, baris tiga tombol) dan `LazyColumn` (isi yang bisa digulir) di `HistoryDetailScreen.kt`.

---

## 7. Minimal 2 Activity berpindah lewat Intent

| Perpindahan | Lokasi |
|---|---|
| Settings -> **HistoryActivity** (Intent eksplisit) | `app/feature/settings/SettingsScreen.kt:446` `context.startActivity(Intent(context, HistoryActivity::class.java))` |
| **HistoryActivity** -> **HistoryDetailActivity** (Intent eksplisit + extra) | `app/feature/history/HistoryActivity.kt:51-53` `openDetail` -> `args.toIntent(this, HistoryDetailActivity::class.java)` |
| **HistoryDetailActivity** -> **ChatResumeActivity** (Intent eksplisit + hasil) | `app/feature/history/HistoryDetailActivity.kt` `perform(OpenChat)` -> `chatSheet.launch(ChatResumeActivity.intent(this, sessionId))`; hasilnya diterima oleh `registerForActivityResult(StartActivityForResult())` |
| Deklarasi Activity | `app/src/main/AndroidManifest.xml:57` (`HistoryActivity`), `:63` (`HistoryDetailActivity`) |

`HistoryActivity` (`app/feature/history/HistoryActivity.kt:20`) menampilkan daftar dan `HistoryDetailActivity` (`app/feature/history/HistoryDetailActivity.kt:32`) menampilkan detail; keduanya Compose.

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

## 9. Listener eksplisit  (versi XML tidak berlaku lagi)

`setOnClickListener` / `setOnCheckedChangeListener` / `AlertDialog.Builder` di layar XML sudah terhapus. Padanan di Compose: callback lambda yang dikumpulkan di `HistoryDetailCallbacks` (`HistoryDetailScreen.kt`) dan disambungkan ke ViewModel di `HistoryDetailActivity.kt:55-64` (`viewModel::onCopyClicked`, dst.); dialog hapus adalah `ConfirmDialog` dengan `onConfirm` / `onDismiss`; hasil dari Activity lain diterima lewat `registerForActivityResult` (`HistoryDetailActivity.kt:42`).

---

## 10. View Binding  (tidak berlaku lagi)

`viewBinding = true`, `HistoryDetailActivityBinding` dan layout XML-nya sudah dihapus; Compose tidak memakai View Binding.

---

## Bonus: arsitektur yang mendukung semuanya

- **Logika di `:core`** (Kotlin murni, bisa diuji di JVM): `core/history/*`, `core/storage/FileHistoryRepository.kt`. Total 92 tes baru, hampir semuanya di `core/src/test/kotlin/com/aipromptbridge/core/history/` (satu lagi di `settings/SettingsTest.kt`).
- **Activity hanya menggambar status dan menjalankan efek**: semua status dan logika ada di `app/feature/history/HistoryDetailViewModel.kt` (`StateFlow` `state`, `effects`, dan fungsi `onFavoriteChanged`, `onCopyClicked`, `onShareClicked`, `onContinueChatClicked`, `onDeleteClicked/Confirmed/Dismissed`). Karena itulah layar XML bisa diganti Compose tanpa mengubah ViewModel sama sekali.
- **Layar daftar (Compose)**: `app/feature/history/HistoryScreen.kt` (`HistoryContent` `:73`, `SearchField` `:146`, `FilterRow` `:170`, `HistoryRow` `:219`), state di `HistoryListViewModel.kt`.

# Sổ tay Kiến trúc Toàn diện, Hướng dẫn Cộng tác & Tích hợp — CamExifSpoofer (`Hook_cam_ximi`)

Tài liệu kỹ thuật chuẩn hóa (đã xác thực trực tiếp từ mã nguồn thực tế tại commit `a9a0fcf`) cho **CamExifSpoofer (`io.github.camexifspoofer`)**, thiết kế để bất kỳ lập trình viên nào cũng có thể:
1. Hiểu trọn vẹn kiến trúc 3 tầng, sơ đồ luồng, bản đồ hook (`com.android.camera` & `com.miui.mediaeditor`), schema cấu hình và cấu trúc segment JPEG của `MiuiCamera`.
2. Tham gia phát triển tiếp mà không phá vỡ các cơ chế chống jank (`0ms` Main Thread), UltraHDR GainMap, DCI-P3 hay chỉnh sửa `micamedit`.
3. Tách lõi để vá APK trực tiếp (Smali), nhúng vào ROM mod hoặc tích hợp vào dự án khác theo giấy phép **GNU GPL-3.0**.

---

## 1. Tổng quan dự án & Môi trường Build / Phát hành

| Hạng mục | Thông số kỹ thuật thực tế |
| :--- | :--- |
| **Tên dự án / Package** | `CamExifSpoofer` / `io.github.camexifspoofer` (`https://github.com/vuong2401/Hook_cam_ximi`) |
| **Nền tảng Hook** | **LSPosed — `libxposed` API 102** (`io.github.libxposed:api:102.0.0` `compileOnly` + `service:102.0.0` `implementation`, `org.luckypray:dexkit:2.2.0`; tuyệt đối không dùng legacy API 93) |
| **Xposed Descriptor** | `META-INF/xposed/module.prop` (`minApiVersion=102`, `targetApiVersion=102`, `staticScope=true`, `exceptionMode=protective`), `java_init.list` (`io.github.camexifspoofer.hook.CamExifModule`) |
| **Target App chính (`scope.list`)** | `com.android.camera` (`MiuiCamera`, bản reverse chuẩn: `6.8.002230.0`, `versionCode=680022300` trên Xiaomi 18 Pro Max `25102RKBEC` / `madrid`, HyperOS Android 17) |
| **Target App phụ (`scope.list`)** | `com.miui.mediaeditor` (`MediaEditorWatermarkHook.kt` — trình chỉnh sửa watermark `micamedit`; **tuyệt đối không hook `com.miui.gallery`**) |
| **Phạm vi hỗ trợ** | Xiaomi / Redmi / POCO từ HyperOS 1 (Android 13+, `minSdk=29`) tới HyperOS 4 (Android 17): máy 1 cam, 3 cam fix khẩu, Dual-Tele (`TELE_1`/`TELE_2`), crop sâu, zoom quang liên tục (`CONTINUOUS_ZOOM_TELE`), khẩu biến thiên, cả Leica lẫn Non-Leica |
| **Build System** | 100% qua **GitHub Actions** (`.github/workflows/build.yml` — AGP `9.1.1` tích hợp sẵn Kotlin, Gradle `9.3.1`, JDK `17`, `compileSdk=37` [`platforms;android-37.0`, `build-tools;37.0.0`], `targetSdk=36`, `minSdk=29`, `buildConfig=true`) |
| **Release Signing & Bảo vệ** | Keystore RSA qua 5 GitHub Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`, `OFFICIAL_SIGNING_SHA256`), tự sinh `dist/checksums.txt`, kiểm tra chữ ký runtime qua `util/BuildIntegrityChecker.kt` (`OFFICIAL`, `SELF_BUILT_OR_DEBUG`, `TAMPERED_PACKAGE`, `UNOFFICIAL_SIGNATURE`) |
| **Giấy phép** | **GNU GPL-3.0-or-later** (`LICENSE`, SPDX headers trên toàn bộ source files) |

---

## 2. Cấu trúc mã nguồn (3 Tầng kiến trúc + Dịch vụ & Tiện ích)

```text
app/src/main/
├── AndroidManifest.xml                      # Khai báo CamExifApp, MainActivity, LogRecorderService, FileProvider & <queries> (camera + mediaeditor)
├── resources/META-INF/xposed/
│   ├── module.prop                          # minApiVersion=102, targetApiVersion=102, staticScope=true, exceptionMode=protective
│   ├── java_init.list                       # io.github.camexifspoofer.hook.CamExifModule
│   └── scope.list                           # com.android.camera, com.miui.mediaeditor (KHÔNG có com.miui.gallery)
├── res/
│   ├── layout/activity_main.xml             # Bố cục 4 tab Stripe 60-30-10, FAB CTA, LiquidGlassNavBar
│   ├── values/strings.xml & values-en/      # Chuỗi giao diện song ngữ Việt – Anh 1-1
│   ├── values/colors.xml & values-night/    # Token màu nền slate lạnh 60-30-10 Light/Dark
│   └── xml/file_paths.xml                   # FileProvider chia sẻ file logcat
└── java/io/github/camexifspoofer/
    ├── CamExifApp.kt                        # Application entry, bind XposedService, sync local -> RemotePreferences, UI prefs (DP storage), xóa DexKit cache
    ├── model/                               # [TẦNG 1: CORE LOGIC THUẦN KOTLIN — KHÔNG PHỤ THUỘC LSPOSED]
    │   ├── SpoofConfig.kt                   # Schema toàn bộ SharedPreferences keys, migrate TagMode.REMOVE từ v2.0.46, effectiveWatermarkDeviceName(), scale text
    │   ├── PresetRepository.kt              # Kho Preset 3 cấp (Tự tạo / Điện thoại 10 hãng / Máy ảnh 8 hãng), phân tách Make/Model EXIF với watermarkText
    │   ├── LensCatalogRepository.kt         # Kho Lens Flagship (Prime + Zoom f/1.7–f/2.8, 14–600mm) cho 8 hãng máy ảnh & khóa cứng FIXED_LENS
    │   ├── OpticsResolver.kt                # Single Source of Truth (LRU 64): Zero-Clamp Aperture-First, FIXED_LENS Digital Crop, ISZ liveFocal35, cam trước
    │   ├── FocalLengthCalculator.kt         # Tính tiêu cự vật lý EXIF từ 35mm-eq theo DeviceCameraProfile hoặc hệ số crop cảm biến
    │   └── HardwareCameraProfiler.kt        # Quét phần cứng Camera Native 3 tầng (Camera2 + Root dumpsys media.camera + In-Process MiuiCamera)
    ├── hook/                                # [TẦNG 2: LỚP HOOK LSPOSED API 102 & XỬ LÝ VỊ TRÍ]
    │   ├── CamExifModule.kt                 # Entry XposedModule API 102 (onPackageReady): điều phối com.android.camera & com.miui.mediaeditor, 7 nhóm hook & chống jank
    │   ├── DexResolver.kt                   # Đọc ApkIdentity (AXML + CRC), fast-path 6.8.002230.0, cache fingerprint & quét động DexKit
    │   ├── ExifAntiCheckEngine.kt           # Ghi đè tag EXIF IFD0/ExifIFD trên Lvf/b, đăng ký động 0xA435, tính APEX/SRATIONAL/UTC, tôn trọng extRemove* & vùng cấm GainMap
    │   ├── LocationResolver.kt              # Reverse-geocode zero-blocking 0ms Main Thread (Spatial RAM/Disk Cache v3, Single-Flight, GMS -> ArcGIS -> Nominatim -> BigDataCloud -> DMS, rút gọn Phường/Xã + Tỉnh, ngắt 2 dòng)
    │   └── MediaEditorWatermarkHook.kt      # Hook riêng com.miui.mediaeditor (3 tầng cache me_dex_* -> fast-path -> DexKit) đọc 0x889E waterName & thu nhỏ tên dài
    ├── ui/                                  # [TẦNG 3: GIAO DIỆN 4 TAB — STRIPE 60-30-10 & LIQUID GLASS, SONG NGỮ VI/EN]
    │   ├── MainActivity.kt                  # Controller 4 tab (Home / Spoof / Extended / Settings), Pre-flight check LSPosed/Root, auto-restart Camera
    │   ├── PresetPickerDialog.kt            # Hộp thoại chọn Preset cây 3 cấp (Nhóm -> Hãng -> Thiết bị), lùi từng bước & xóa preset tự tạo
    │   ├── LiquidGlassNavBar.kt             # Thanh điều hướng phẳng chuẩn Stripe (cornerRadius 14dp, elevation 0dp, kéo lướt spring + haptic + backdrop blur API 31+)
    │   ├── ThemeColorEngine.kt              # Bộ máy màu 60-30-10 (Dynamic Color ON/OFF, Color Spec 2021/2025, Tonal Spot/Expressive, WCAG >= 4.5)
    │   ├── CropImageView.kt                 # Custom View thuần Android cắt ảnh nền khóa tỷ lệ 1:1 màn hình thực (kéo/zoom/double-tap/lưới 3x3)
    │   ├── BackgroundCropDialogFragment.kt  # Dialog cắt, lưu & cắt lại ảnh nền custom_bg.jpg / custom_bg_source.jpg
    │   └── LogExporter.kt                   # Điều phối xuất logcat, che PII (GPS/địa chỉ), lưu MediaStore.Downloads & chia sẻ FileProvider
    ├── service/
    │   └── LogRecorderService.kt            # Foreground Service (specialUse) ghi logcat nền (su -c logcat / fallback) lọc theo từ khóa camera + mediaeditor
    └── util/
        └── BuildIntegrityChecker.kt         # Xác thực packageName & SHA-256 chữ ký APK chính chủ lúc chạy
app/src/test/java/io/github/camexifspoofer/  # [JVM UNIT TESTS — CHẠY TRONG CI gradle testReleaseUnitTest]
    ├── hook/LocationResolverTest.kt         # Kiểm thử kịch bản 50 km/h (dmsCoords tươi, bán kính động, RAM>Disk, selectFresherLocation, passive trigger)
    ├── hook/ExifAntiCheckEngineTest.kt      # Kiểm thử spoof GPS xóa SPOOF_STRIP_AUX_GPS_TAGS, stripGps & chế độ giữ nguyên GPS thật
    └── model/SpoofConfigTest.kt             # Kiểm thử parse GPS, round-trip config_updated_at/epoch & đồng bộ local -> remote CamExifApp
```

---

## 3. Sơ đồ luồng hoạt động chi tiết (Mermaid)

### 3.1. Luồng tổng thể trong `com.android.camera` & `com.miui.mediaeditor`

```mermaid
flowchart TD
    A["Khởi động target process"] --> B["CamExifModule.onPackageReady"]
    B -- "com.miui.mediaeditor" --> ME["MediaEditorWatermarkHook.install"]
    ME --> ME1["3 tầng resolve: me_dex_fp_v4 -> Fast-path -> DexKit plain-text"]
    ME1 --> ME2["Đọc 0x889E waterName, ẩn logo XIAOMI cục bộ, sửa wrap/i18n 3 mẫu Check-in & trim/scale tên máy"]

    B -- "com.android.camera" --> C["Đọc SpoofConfig từ RemotePreferences (Listener + TTL 2000ms)"]
    B -- "com.android.camera" --> D["DexResolver.resolve + Thread nền CamExifExtraInit"]
    D --> E["HardwareCameraProfiler (Camera2 + openCamera + Cache JSON)"]

    F["Mở menu chọn Watermark / Live Preview (Main Thread)"] --> G["BFS Sanitize Tree (depth <= 10, visited < 160)"]
    G --> H["ClassFieldMeta Cache + ThreadLocal Guard + Memoize 120ms"]

    I["Nhận GPS thật / Fake GPS (Passive Listener)"] --> J["LocationResolver (0ms Main Thread, Spatial RAM/Disk Cache + Prewarm)"]
    J --> K["Địa chỉ VI/EN (Ngắn / Đầy đủ) + Wrap 2 dòng"]

    L["Người dùng bấm nút Chụp"] --> M["Hook E0 / v0 & Lvs/o.e & Lvs/h.e (Watermark Text & JSON)"]
    M --> N["OpticsResolver.resolve (Single Source of Truth, LRU 64)"]
    N --> O["Render Watermark đồng bộ: Tên riêng + Focal/FNumber + Địa chỉ"]

    L --> P["Hook Lvf/b.Z() & f0([B) (Ghi EXIF JPEG — Saver Thread)"]
    P --> Q["ExifAntiCheckEngine.apply (dùng chung OpticsResolver)"]
    Q --> R["Ghi Make/Model, 0x9A00=cleanModel, 0x889E=waterName, Lens*, APEX, GPS UTC"]

    L --> S["Hook APP5 CLOUD_WATER ZIP: a.J() & Lyf/d.h()"]
    S --> T["Sửa userConfig.json + Cache verifiedCloudZipKey (CRC32)"]

    O --> U["MiuiCamera đóng gói JPEG hoàn chỉnh"]
    R --> U
    T --> U
    U --> V["Giữ nguyên 100% UltraHDR GainMap, MPF, ICC DCI-P3 & micamedit"]
```

### 3.2. Luồng tính toán quang học (`OpticsResolver` — Single Source of Truth)

```mermaid
flowchart TD
    S0["Input: cfg, profile, isFrontCamera, liveFocal35, livePhysicalFocalMm, liveFNumber, userOverrides"] --> S1{"Cam trước (LENS_FACING_FRONT)?"}
    S1 -- "Có & ext_apply_front_camera = false" --> S2["Bỏ qua Auto-Match Lens, giữ nguyên quang học gốc"]
    S1 -- "Cam sau (hoặc bật áp cam trước)" --> S3{"Loại Preset & deviceSpoofEnabled?"}
    S3 -- "Điện thoại / Tắt deviceSpoofEnabled" --> S4["Tra PhysicalLensBand khớp liveFocal35 -> physicalFocal = targetFocal35 / nativeCropFactor"]
    S3 -- "Máy ảnh FIXED_LENS (Q3, X100VI, GR III)" --> S5["Khóa cứng Lens & FocalLength gốc; kẹp FNumber >= maxAperture; zoom xa hơn tính DigitalZoomRatio = target/base"]
    S3 -- "Máy ảnh thay ống kính" --> S6["desiredPhysical = targetFocal35 / preset.cropFactor"]
    S6 --> S7{"Tầng 1: Có lens đúng ngàm với maxAperture <= targetFNumber + 0.05?"}
    S7 -- "Có (Zero-Clamp)" --> S8["Mốc Prime (<=5%): ưu tiên Prime Flagship; Mốc zoom lửng: ưu tiên Zoom Flagship khẩu lớn; giữ nguyên FNumber thật"]
    S7 -- "Không có lens đủ khẩu lớn" --> S9["Tầng 2 (Fallback): Chọn lens flagship gần desiredPhysical nhất + kẹp finalFNumber = max(targetFNumber, lens.maxAperture)"]
    S8 --> S10["Trả ResolvedOptics (Watermark & EXIF dùng chung) + reset DigitalZoomRatio = 1.0"]
    S9 --> S10
```

### 3.3. Luồng tách hiển thị EXIF (`com.miui.gallery`) vs Chỉnh sửa Watermark (`com.miui.mediaeditor`)

```mermaid
flowchart LR
    A["Chụp ảnh trong com.android.camera"] --> B["ExifAntiCheckEngine.apply"]
    B --> C["APP1 EXIF 0x0110 Model = cleanModel"]
    B --> D["APP1 EXIF 0x9A00 XiaomiProduct = cleanModel"]
    B --> E["APP1 EXIF 0x889E XiaomiAuxiliaryInfo: waterLogo='', waterName=wmName"]

    D --> F["com.miui.gallery (KHÔNG hook) -> Chi tiết ảnh hiển thị đúng EXIF Model"]
    E --> G["com.miui.mediaeditor (MediaEditorWatermarkHook) -> Đọc waterName làm tên Watermark"]
    G --> H["micamedit giữ nguyên tên Watermark riêng + thu nhỏ tên dài; ảnh gốc không bị ảnh hưởng"]
```

---

## 4. Bản đồ Hook chi tiết & Công thức xử lý dữ liệu

### 4.1. Bảng 7 nhóm Hook trong `com.android.camera` (`CamExifModule.kt` & `DexResolver.kt`)

| Nhóm Hook | Điểm đích trên `MiuiCamera 6.8.002230.0` | Luồng chạy | Dữ liệu can thiệp & Lưu ý kỹ thuật |
| :--- | :--- | :--- | :--- |
| **1. Ghi EXIF JPEG** | `Lvf/b;->Z()V`, `f0([B)[B` (gọi `U`, `N`, `f`) | Background / Saver | Gọi `ExifAntiCheckEngine.apply(...)` trước khi chốt `APP4: XIAOMI_CUSTOMIZE` và trước khi xuất segment `APP1` JPEG/HEIF nên offset `MPF`/`XMP` của UltraHDR GainMap tự động chính xác. |
| **2. Watermark thông số quang học** | `com.xiaomi.cam.watermark.a;->E0(...)`, `v0(...)`, `k(Z)V`; `Lvs/d;->o(...)` | Background / Render | Lưu `lastWmLiveFocal35`, `lastWmLiveFNumber` và gọi `resolveWatermarkOptics(...)` để đồng bộ tiêu cự + khẩu độ khớp 100% với `Lvf/b`. |
| **3. Watermark JSON & Thăng hạng Vị trí** | `Lvs/o;->e(...)`, `Lvs/h;->e(...)`, `com.xiaomi.cam.watermark.b;->f(...)` | Background / Preview | Đồng bộ `@{focal}` / `@{aperture}` / text vị trí trong JSON gửi MIVI; khi bật `hideWatermarkExif`, giữ switch gốc bật, thay text Exif bằng `" "` và thăng hạng dòng Vị trí lên đúng hàng Exif trên cả Preview (`b->f`) lẫn Capture (`Lvs/h->e`). |
| **4. Watermark Tree, Tên thiết bị & Logo** | `a;->J0(...)`, `g(...)`, `P0(F)V`; `Lvs/m;->o(...)`; `Lvs/g;->e(...)`; `LDs/b;->f(...)`; `LDs/c;->e(...)`; Classic non-Leica | Main Thread | Khi `deviceSpoofEnabled = true`: xóa `deviceLogo`, ẩn `native_device_logo`/`mi_logo` (giữ chấm đỏ Leica), in `effectiveWatermarkDeviceName()` chống lặp hãng, thu nhỏ chữ tên dài (`Lvs/o;->r:F` & `LDs/c;->x:F` với `WeakHashMap` chống nhân lặp). Tắt `deviceSpoofEnabled` khôi phục 100% tên/logo & `baseScale` gốc. |
| **5. `CLOUD_WATER` ZIP (`micamedit`)** | `com.xiaomi.cam.watermark.a;->J()[B` và `Lyf/d;->h([B)V` | Background / Saver | Giải nén `userData/current/userConfig.json` trong APP5 ZIP; nếu `stripGps = true` thì tắt toàn bộ vị trí (`location_off` / `layout_loc_off`); nếu tắt thì ghi địa chỉ VI/EN (có `\n` nếu ngắt 2 dòng) vào `location_data_address` & `location_data_complete_address`, **không** tự ép `location_option = "location_complete_address"`; cache theo `verifiedCloudZipKey` (CRC32). |
| **6. Vị trí, GPS, `NormalLocationManager` & Lifecycle Gate** | `Camera` & `CameraActivity` (`onResume/onPause/onStop`); `LocationManager#requestLocationUpdates`; `Li6/f;->b/c/j/k/l` & `Li6/f$a;->onLocationChanged`; `LO5/d;->i/d/e/c/h`; `Lu5/c;->i`; `a;->A0/F0/z0`; `MIVITag.getParams()`; `Lvs/j;->q`, `Lvs/l;->q`; `LM1/f;->a/b` | Main (`0ms`) / Background | Giữ GNSS liên tục khi foreground (chỉ chặn `Li6/f;->k()` từ `onLocationChanged`, không chặn `onPause`/`onStop`), chặn mutate timestamp `l()`, chống `network` che bóng & chống tự đầu độc `camexif_parsed`, sửa `F0` giữ `mixTextId`, móc `MIVITag.getParams()`, ngắt sớm `MetokGeocodeService` CN ROM, xử lý `stripGps` / tọa độ giả lập (kèm xóa `SPOOF_STRIP_AUX_GPS_TAGS`) / reverse-geocode VI-EN, giữ `\n` (`maxLines >= 2`) và scale động theo `computeLocationTextScale`. |
| **7. Phần cứng Camera & Facing** | `android.hardware.camera2.CameraManager#openCamera(...)` + `HardwareCameraProfiler` | Background | Theo dõi `LENS_FACING_FRONT`/`BACK` thời gian thực và bổ sung `DeviceCameraProfile` gồm danh sách `PhysicalLensBand` xếp theo `minFocal35` (`UW` -> `MAIN` -> `TELE_1` -> `TELE_2` / `CONTINUOUS_ZOOM_TELE` + `FRONT`). |

### 4.2. Bảng Hook `com.miui.mediaeditor` (`MediaEditorWatermarkHook.kt`)

- **Chiến lược resolve 3 tầng:** Cache `RemotePreferences(cam_exif_dex_cache)` theo fingerprint với prefix riêng `me_dex_*` (`me_dex_fp_v4`) → Fast-path reflection xác minh chặt chữ ký → DexKit fallback chỉ dùng chuỗi plain-text (tránh các chuỗi bị mã hóa XOR `0xB7FC` qua `Ldw/b;->a(String)` trong `Lq80/j`, `Ly60/s0`, `Ly60/x0`, `Lnt/b`). Ba nhóm hook (`CoreTargets`, `UnlockTargets`, `CheckInTargets`) resolve & cài độc lập.
- **Dấu hiệu nhận diện ảnh đã spoof (bảo vệ tuyệt đối ảnh gốc):** `aux != null`, `buildDevice` (`a`) khác rỗng, `waterLogo` (`c`) rỗng (`""`), `waterName` (`d`) khác rỗng và `version` (`h`) `!= -1`.
- **Mở khóa Watermark ẩn (`unlock_media_editor_wm`, mặc định `false`):** Chỉ chạy khi `enabled && unlockMediaEditorWatermarks`, mở khóa toàn bộ mẫu Cloud & Local (Leica độc quyền `lcc_*`/`xuanyuan`/`aurora`/`ishtar`, Ngày lễ, Julián Alvarez, Disney, Victoria...) trong `com.miui.mediaeditor` mà vẫn giữ check tương thích `minWmVer` & `supportDisplayApp`.

| Mục đích | Class & Method đích | Neo DexKit plain-text & hành vi |
| :--- | :--- | :--- |
| **Verify `WatermarkAuxiliaryData`** | `Lq80/h;->h()Z` (`a/c/d/h`) | Neo `"WatermarkAuxiliaryData(deviceName="`; trả `true` cho ảnh spoof dù `waterLogo == ""` để `MediaEditor` không bỏ qua `XiaomiAuxiliaryInfo`. |
| **Lấy `deviceLogo`** | `Lq80/j;->e(Lpc/b;Lq80/h;Z)String` | Neo `"check info, product = "` (static method còn lại không gọi `String.format`/`String.hashCode`); trả `""` cho ảnh spoof để bỏ logo Xiaomi thừa. |
| **Lấy `deviceName` & `fullDeviceName`** | `Lq80/j;->o(...)String` & `Lq80/j;->l(...)String` | Phân biệt bằng `addInvoke` tới `String.hashCode` (`o`) và `String.format` (`l`); trả `waterName` từ `0x889E` thay vì `XiaomiProduct`. |
| **Trim & Auto-scale `WmModelView` (tùy chọn)** | `Lum0/l;->o(String,String,Z,Z)V`, `Lum0/n;->p:String`, `Lum0/n;->r:F` | Neo `"updateModelString: "`; xóa khoảng trắng đầu chuỗi khi `logo == ""` và áp `SpoofConfig.computeDeviceNameTextScale` qua `WeakHashMap` chống nhân lặp. |
| **Ẩn ảnh logo `XIAOMI` hardcode trên 6 mẫu Local Pendant Leica (`leica_2/3/7/8/9/10`)** | `element/c;->d/e(...)V`, `TextElement;->d(...)V`, `WatermarkRenderData`, `Lk70/c;->a:String` | Neo 1-hit `"darkSrc"` + `"scaleType"`; ẩn `ImageElement` mang `photo_editor_gallery_frame_dark/white_xiaomi_logo` trên ảnh spoof (`0x889E`) hoặc ảnh có `Make` không thuộc Xiaomi/Redmi/POCO (giữ nguyên ảnh Xiaomi gốc), xóa `leftMargin` thừa trên `TextElement` liền kề và auto-fit cỡ chữ cho cột hẹp `leica_8` (`252f * scale`) & `leica_2` (`490f * scale`) cho cả Preview lẫn Export. |
| **U1. Mở khóa Cloud Watermark (`watermark_config_v3`)** | `Ly60/s0;->a(Le70/c;List)Le70/c` | Neo `"get time form network done, result = "`; bổ sung mọi `watermarkId` hỗ trợ `"ALL"`/`"EDITOR"` vào `exceptFilterWatermarkIds` rồi `chain.proceed` để vượt toàn bộ lọc máy/vùng/ngày/độ dài tên mà vẫn giữ check `minWmVer` gốc. |
| **U2–U4. Mở khóa Local Watermark (`LocalXml`) & Engine Leica** | `Ly60/l;->d(...)LinkedHashMap`, `Lr70/h;-><init>()V`, `CloudWatermarkMaker;->l(Z)Z`, `Lnt/b;->b/g/h/i()Z`, `Lrt/a;->b/h/i()Z` | Bọc `ThreadLocal` bật cờ Leica/Xiaomi/Victoria/Disney 1-2-3 & tắt `miui_lite` chỉ trong phạm vi `Ly60/l;->d` và `CloudWatermarkMaker;->l`, đồng thời chèn `Lr70/h` (`leica_11`) vào tab `"leica"` nếu chưa có. |
| **U5. Chặn `PhotoWmManager` xóa mẫu đã tải** | `Lml0/n0;->b(Z)V` | Neo `"filterData: E "` + `"filterByDevice: currentDeviceName = "`; bỏ qua `chain.proceed()` để `LimitationUtil` không lọc/xóa gói watermark độc quyền khỏi RAM/bộ nhớ. |
| **U6. Bỏ chặn EXIF/series khi áp dụng mẫu** | `Ly60/x0;->a(...)Lg70/a`, `Lg70/a$a;->a` | Neo `"find pendant watermark failed, type["` + `"UnSupport(messageId="`; chuyển kết quả `UnSupport` thành `Lg70/a$a.a` khi `categoryId != null` để áp dụng được mọi mẫu Leica/LCC/vùng lên bất kỳ ảnh nào. |
| **CI1–CI4. Sửa wrap địa chỉ & bản địa hóa 3 mẫu Check-in / Chấm công** | `watermark.a;->a0/Z/o`, `Lum0/i;->q` (`E/F`), `Lwm0/b$a;->d`, `Lum0/o;->o` (`A/D`), `watermark.b;->c`, `Lom0/a;->i` | Neo `"setLocationAddressType: "`, `"toChars(codePoint)"`, `"Illegal time format pattern: "`, `" createWaterBitmap start with layer "`; chỉ khớp đúng 3 mẫu Check-in (đồng thời có `WmLocationView` + [`WmTimeView` non-lunar chứa `E` hoặc nhãn chứa `"打卡"`], không đụng watermark khác); thay vòng lặp cắt ký tự bằng làm phẳng `\n` + `StaticLayout.Builder` ngắt theo từ và đổi `12月`/`星期四`/`打卡记录` sang VI/EN theo `app_language` của `CamExifSpoofer` (có auto-scale nhẹ & bảo toàn text người dùng tự sửa). |

### 4.3. Công thức toán học Anti-Check (`ExifAntiCheckEngine.kt`)

- **Hệ số crop phần cứng native:** $\text{nativeCropFactor} = \frac{43.2666}{\sqrt{w^2 + h^2}}$ (từ `SENSOR_INFO_PHYSICAL_SIZE`).
- **Khẩu độ APEX (`ApertureValue` & `MaxApertureValue`):** $A_v = 2 \log_2(N)$ — kiểu **`URATIONAL` không dấu**, clamp `>= 0.0` (`"0/1"` cho ống siêu mở như `f/0.95`), luôn đảm bảo `MaxApertureValue <= FNumber`.
- **Tốc độ màn trập APEX (`ShutterSpeedValue`):** $T_v = -\log_2(t)$ — **bắt buộc ghi kiểu `SRATIONAL` (có dấu)** để phơi sáng dài `> 1s` (VD `2s` -> `-1.0`) không bị tràn số.
- **Độ sáng xấp xỉ (`BrightnessValue`):** $B_v = A_v + T_v - \log_2(\text{ISO} / 3.125)$ — kiểu `SRATIONAL` (tùy chọn `ext_sync_brightness`, mặc định tắt; `ISO` luôn kẹp `1..65535`).
- **Đồng bộ thời gian GPS UTC xác định:** `GPSDateStamp` + `GPSTimeStamp` = `DateTimeOriginal - OffsetTimeOriginal - ((SubSecTimeOriginal % 4) giây)` (độ trễ xác định `0..3s`, **không dùng random** để 2 lượt hook `Lvf/b;->Z()` và `f0([B)` luôn ghi trùng khớp tuyệt đối cùng 1 giây).
- **Quy chuẩn `Lvf/b` (`MiuiExifInterface`):**
  - Tên tag bắt buộc: `"FocalLengthIn35mmFilm"`, `"ExposureBiasValue"`, `"DateTime"`/`"DateTimeDigitized"`, `"XiaomiProduct"`.
  - `"LensSpecification"`: bắt buộc 4 phân số `URATIONAL` cách nhau bởi **dấu phẩy `,`** (VD `"50/1,50/1,14/10,14/10"`), không dùng khoảng trắng.
  - Đăng ký động tag `0xA435` (`LensSerialNumber`, kiểu ASCII `2`) vào bảng ExifIFD của `Lvf/b` 1 lần duy nhất (`ensureLensSerialTagRegistered`).

---

## 5. Cấu trúc JPEG `MiuiCamera`, Tag Đặc thù & Vùng Cấm

Hiểu đúng cấu trúc các segment trong file JPEG xuất từ `MiuiCamera` là điều kiện bắt buộc để không làm hỏng UltraHDR hay tính năng chỉnh sửa gốc:

| Segment JPEG / Tag | Vai trò trong HyperOS | Quy tắc xử lý của `CamExifSpoofer` (tại `a9a0fcf`) |
| :--- | :--- | :--- |
| **`APP1 EXIF` (`0x0110` `Model`)** | Mã máy chuẩn quốc tế (mọi app soi EXIF ngoài đọc tag này). | Khi `deviceSpoofEnabled = true`: ghi `cleanModel` (VD: `SM-S938B`, `ILCE-1`). |
| **`APP1 EXIF` (`0x9A00` / Tag `39424` `XiaomiProduct`)** | Tag ASCII riêng của Xiaomi (ExifTool gọi là `XiaomiModel`, đồng bộ vào `APP4: XIAOMI_CUSTOMIZE`). **`com.miui.gallery`** đọc tag này để hiển thị trong trang Chi tiết ảnh. | Nếu `stripXiaomiTags = true`: xóa `XiaomiProduct`, `themeCustomize`, `MakerNote`, `XiaomiComment`. Nếu `false` và `deviceSpoofEnabled = true`: **luôn ghi đúng `cleanModel`** (tuyệt đối không ghi `customWatermarkText`) để HyperOS Gallery hiển thị chuẩn EXIF `Model`. |
| **`APP1 EXIF` (`0x889E` `XiaomiAuxiliaryInfo`)** | JSON phụ trợ chứa `waterLogo`, `waterName`, `buildDevice`, `version`... | Ghi `waterLogo = ""`, `waterName = effectiveWatermarkDeviceName()` (hỗ trợ cả ký tự Unicode như `α` hoặc tên tùy biến riêng). `MediaEditorWatermarkHook` đọc lại trường này khi chỉnh sửa trong `com.miui.mediaeditor`, bảo toàn hoàn toàn ảnh gốc không spoof. |
| **`APP5 CLOUD_WATER` ZIP (`userConfig.json`)** | Chứa cấu hình khung watermark cho `micamedit` (`location_data_*`, `watermark_id`, `font_scale`...). Không có trường tên thiết bị riêng. | Xóa sạch GPS khi `stripGps = true`; khi tắt `stripGps` chỉ cập nhật chuỗi địa chỉ VI/EN vào `location_data_address` / `location_data_complete_address`, giữ nguyên cấu trúc ZIP & cache `verifiedCloudZipKey`. |
| **`APP1 XMP` (`Container:Directory`, `hdrgm:*`, `<madrid_image .../>`)** | Khai báo UltraHDR GainMap và tọa độ chỉnh sửa `micamedit`. | **VÙNG CẤM — TUYỆT ĐỐI KHÔNG XÓA / KHÔNG SỬA.** |
| **`APP2 MPF` & `Trailer.GainMapImage`** | Bản đồ sáng UltraHDR (`NumberOfImages=2`, `MPImageStart`, `MPImage2`). | **VÙNG CẤM — TUYỆT ĐỐI KHÔNG ĐỤNG TỚI.** |
| **`APP2 ICC_Profile`** | Không gian màu `sRGB EOTF with DCI-P3 Color Gamut`. | **VÙNG CẤM — mặc định `ext_color_space = "KEEP"` để giữ màu DCI-P3 & UltraHDR.** |
| **Hình học & Thumbnail** | `ImageWidth/Height`, `Orientation`, `ThumbnailOffset/Length`. | **VÙNG CẤM — tránh xoay ngược ảnh hoặc lỗi giải mã JPEG.** |

*Giới hạn kỹ thuật:* Hook APP1 chỉ áp dụng trên **JPEG**. Khi chụp `RAW + JPG` ở Pro Mode, file `.dng` đi kèm giữ nguyên metadata gốc của cảm biến.

---

## 6. Bản đồ toàn bộ `SharedPreferences` Keys & Cơ chế Migrate

### 6.1. File `cam_exif_config` (`CamExifApp.PREF_NAME` — `RemotePreferences` + `DeviceProtectedStorage`)

| Nhóm | Keys thực tế trong `SpoofConfig.kt` | Mặc định / Ghi chú |
| :--- | :--- | :--- |
| **Lõi & Thiết bị (Tab 2)** | `enabled` (`true`), `device_spoof_enabled` (`true`), `make` (`"Apple Inc."`), `model` (`"iPhone 18 Pro Max"`), `custom_wm_text` (`""`), `strip_xiaomi_tags` (`false`) | `effectiveWatermarkDeviceName()` tôn trọng `custom_wm_text` kể cả khi tắt `device_spoof_enabled`. |
| **Quang học & Gallery Editor (Tab 2)** | `custom_optical_enabled` (`false`), `hide_watermark_exif` (`false`), `unlock_media_editor_wm` (`false`), `app_language` (`"vi"`), `focal_35mm` (`""`), `focal_calc_mode` (`"AUTO_PHONE"`), `fnumber` (`""`), `exposure_time` (`""`), `iso` (`""`) | Để trống = Pass-through cảm biến; `ISO` kẹp `1–65535`; `hide_watermark_exif` và `unlock_media_editor_wm` độc lập với `custom_optical_enabled` và `device_spoof_enabled`; `app_language` tự đồng bộ từ cài đặt ngôn ngữ của app (`vi`/`en`) xuống `RemotePreferences`. |
| **GPS & Địa chỉ (Tab 2)** | `strip_gps` (`false`), `watermark_location_mode` (`"AUTO_VI"`), `watermark_location_detail` (`"FULL"`), `custom_location_text` (`""`), `gps_spoof_enabled` (`false`), `gps_latitude`, `gps_longitude`, `gps_altitude`, `gps_processing_method` (`"KEEP"`), `gps_sync_utc_time` (`true`), `gps_zero_speed` (`true`), `location_cache_epoch` (`0L`), `config_updated_at` (`0L`) | `strip_gps` ưu tiên cao nhất (xóa EXIF + Watermark + `CLOUD_WATER`); `location_cache_epoch` tăng khi Lưu/đổi cấu hình GPS; `config_updated_at` giúp `CamExifApp.syncLocalToRemote` đẩy `local -> remote` khi `local` mới hơn. |
| **Cache dữ liệu & Preset** | `hw_camera_profile_json`, `custom_presets_json` | Cache `DeviceCameraProfile` theo `Build.FINGERPRINT` & danh sách Preset tự tạo (`PresetRepository`). |
| **Tab 3 — Nhóm 1 (Lens/Body)** | `ext_auto_flagship_lens` (`true`), `ext_apply_front_camera` (`false`), `ext_watermark_focal_mode` (`"PHYSICAL"`), `ext_lens_make`, `ext_lens_model`, `ext_lens_spec`, `ext_lens_serial`, `ext_body_serial`, `ext_software` | `ext_auto_flagship_lens` chỉ chạy khi `deviceSpoofEnabled = true`, preset là **Máy ảnh** và ô `ext_lens_make`/`ext_lens_model` để trống. |
| **Tab 3 — Nhóm 2 (Tác giả)** | `ext_artist`, `ext_copyright`, `ext_camera_owner`, `ext_image_description`, `ext_user_comment` | Rỗng = giữ nguyên (trừ khi có cờ migrate `*_remove = true`). |
| **Tab 3 — Nhóm 3 (Auto-Sync)** | `ext_sync_aperture` (`true`), `ext_sync_shutter` (`true`), `ext_sync_focal` (`true`), `ext_sync_digital_zoom_reset` (`true`), `ext_sync_sensitivity` (`true`), `ext_sync_brightness` (`false`), `ext_sync_datetime_subsec` (`false`) | Chỉ ghi tag khi có override hoặc công tắc tương ứng bật; không ghi đè vô điều kiện lên ảnh gốc. |
| **Tab 3 — Nhóm 4 (EXIF phụ)** | `ext_max_aperture` (`""`), `ext_exposure_program`, `ext_exposure_mode`, `ext_metering_mode`, `ext_exposure_comp` (`""`), `ext_white_balance`, `ext_light_source`, `ext_flash`, `ext_scene_capture_type`, `ext_contrast`, `ext_saturation`, `ext_sharpness`, `ext_digital_zoom` (`""`), `ext_color_space` | Toàn bộ picker mặc định `"KEEP"` (an toàn cho Pro/Manual Mode và UltraHDR/DCI-P3). |
| **Migrate từ bản cũ (`v2.0.46`)** | 6 cờ `ext_lens_make_remove`, `ext_lens_model_remove`, `ext_software_remove`, `ext_artist_remove`, `ext_copyright_remove`, `ext_user_comment_remove` + fallback đọc 12 legacy keys (`*_mode`/`*_val`) | `CamExifApp.syncLocalToRemote` tự động đồng bộ `local -> remote` khi `!remote.contains("device_spoof_enabled")`, đồng bộ `hw_camera_profile_json` và bảo toàn `TagMode.REMOVE` cũ. |

### 6.2. File `cam_exif_ui_prefs` (`CamExifApp.UI_PREF_NAME` — `DeviceProtectedStorage`)
12 keys: `theme_mode` (`0`), `floating_nav` (`true`), `dynamic_color` (`false`), `color_spec` (`"2021"`), `palette_style` (`"TONAL_SPOT"`), `app_language` (`"vi"`), `liquid_glass_enabled` (`true`), `glass_opacity` (`55`), `glass_blur_dp` (`18`), `custom_bg_enabled` (`false`), `bg_blur_dp` (`6`), `bg_dim_alpha` (`45`).

### 6.3. File `cam_exif_dex_cache` (`CamExifApp.CACHE_PREF_NAME` — `RemotePreferences` + local)
- `com.android.camera`: `dex_cache_fingerprint_v11`, `dex_extra_wm_fp_v4` cùng các key `dex_*` và `dex_normal_loc_*` của `DexResolver`.
- `com.miui.mediaeditor`: `me_dex_fp_v4` cùng các key `me_dex_*` của `MediaEditorWatermarkHook` (`CoreTargets` gồm `LocalLogoTargets` + `UnlockTargets` + `CheckInTargets`).

---

## 7. Cơ chế Chống Jank & Tối ưu hiệu năng bắt buộc phải giữ

Mọi cộng tác viên hoặc người port sang APK/ROM **tuyệt đối không được xóa** các cơ chế sau (đã giải quyết lỗi treo 3–5s khi chụp lần đầu và RenderJank 438–615ms khi mở menu Watermark):

1. **Khóa biên đồ thị BFS trong `sanitizeWatermarkTree`:** Chặn tuyệt đối `Context`, `View`, `Drawable`, `Bitmap`, `Paint` và lớp ngoài package watermark; giới hạn cứng `depth <= 10`, `visited < 160` (`IdentityHashMap`).
2. **Cấm `Class.getMethods()` / gọi nhầm `a(): String`:** `extractAnyNodeId` chỉ đọc ID chính thống hoặc field `"b"` kiểu `String`.
3. **Cache reflection, setter & scale gốc:** `classFieldCache` (`ConcurrentHashMap<Class<*>, ClassFieldMeta>`), `wmTextSetterCache`; bỏ qua ghi nếu text mới trùng hệt text cũ; 3 `WeakHashMap` (`baseModelTextScaleMap`, `baseLocationScaleMap`, `baseDecorTextSizeMap` và `baseModelScaleMap` trong `MediaEditorWatermarkHook`) chống nhân lặp scale.
4. **Re-entrancy guard & Memoization:** `sanitizingThreadLocal` (`ThreadLocal<Boolean>`) chống đệ quy; tắt `mi_logo` tối đa 1 lần mỗi instance root (`logoDisabledRoots`); memoize `sanitizeWatermarkTree` trong `SANITIZE_MEMO_TTL_MS = 120ms`.
5. **Cache Config, Optics & ZIP:**
   - `RemotePreferences` gắn `OnSharedPreferenceChangeListener` + RAM cache `CONFIG_CACHE_TTL_MS = 2_000L` (xóa cache khi `Camera.onResume()`).
   - `OpticsResolver`: LRU `64` mục với key chứa `round(targetFNumber * 100)` an toàn cho khẩu biến thiên / Portrait Mode.
   - `verifiedCloudZipKey` (khóa theo `size + CRC32 + configSig`) tránh giải nén/nén ZIP `CLOUD_WATER` trùng lặp.
6. **Location Zero-Blocking (`LocationResolver.kt`):**
   - **Main Thread `0ms`:** Hit Spatial RAM Cache (LRU `16`, TTL `30m`, bán kính hit tĩnh `50m` `FULL` / `120m` `SHORT`, thu hẹp `35m` / `80m` khi `speed >= 5.0 m/s`) ưu tiên tuyệt đối hơn Disk Cache v3 (`camexif_location_cache.json`, tối đa `10` mục, TTL `24h`, lưu `epoch` đồng bộ `location_cache_epoch` trong `diskWriteLock`, tự background-refresh sau buộc dừng Camera); mọi nhánh trả về luôn làm mới `dmsCoords` theo tọa độ hiện tại; miss trả fallback gần nhất (`<= 90m` `FULL` / `<= 350m` `SHORT` khi tĩnh, bỏ fallback cũ trả thẳng DMS khi `speed >= 5.0 m/s`) và đẩy Single-Flight nền (grid `50m`/`90m`).
   - **Background Thread:** Không dùng Disk Cache 24h ở lần tra cứu chính (`allowDiskStale = false`), chờ Single-Flight tối đa `2200ms` (GMS `1300ms` kèm backoff `3m` sau 2 timeout liên tiếp, truyền `deadlineElapsedMs` vào `fetchFromNetworkTiers()` để trả ngay `briefArcGisFallback ?: briefGmsFallback` khi ngân sách `< 450ms` -> ArcGIS World Geocoder -> Nominatim có kiểm duyệt `ISO3166-2-lvl4`/`state`/`province` chống lỗi biên giới VN -> BigDataCloud -> DMS; HTTP connect `<= 1000ms` / read `<= 1200ms`), tự skip Metok `10m` khi gặp CJK/VI không dấu trong vùng Việt Nam, lọc adaptive ngoài trời (`<= 35m`: `2s`, `50m` `FULL`/`100m` `SHORT`) & trong nhà (`> 35m`: `12s`, `150m`/`250m`) kèm vượt cooldown khi nhảy `>= 100m` hoặc `movingFast && dist >= minDist` (anti-spam `1s`), tuyệt đối không ghi tọa độ/địa chỉ thật ra Logcat.

---

## 8. Hướng dẫn Cộng tác (Contributor Workflow)

1. **Nắm nhanh lịch sử thay đổi:** Chạy `git log -n 10 --oneline --name-status` (chỉ `git show <hash>` với commit cần đọc sâu).
2. **Nhánh & Quy tắc Build:** Tạo nhánh riêng (`feat/...`, `fix/...`) trước khi sửa `CamExifModule.kt`, `ExifAntiCheckEngine.kt` hoặc `MediaEditorWatermarkHook.kt`. Build 100% qua GitHub Actions (`.github/workflows/build.yml`), không cần cài Android SDK 37 local.
3. **Quy tắc Commit & đồng bộ Rule:** Commit message tiếng Anh ngắn gọn (`feat:`, `fix:`, `refactor:`, `ui:`, `docs:`, `ci:`). Khi có thay đổi kiến trúc/tính năng lớn, đồng bộ ngay `GEMINI.md`, `.agents/rules/*.md` và `docs/ARCHITECTURE.md` trong cùng phiên.
4. **Checklist 7 bài test hồi quy bắt buộc trước khi merge:**
   - **Test 1 (Pass-through):** Tắt override → thông số khớp 100% cảm biến gốc, UltraHDR GainMap & `micamedit` hoạt động bình thường.
   - **Test 2 (Watermark ↔ EXIF):** Chụp các mốc UW / Main / Tele / Zoom quang trên Preset Máy ảnh → tiêu cự & khẩu độ trên Watermark khớp 100% với EXIF; app ngoài đọc đủ `LensMake`/`LensModel`/`LensSpecification`/`MaxApertureValue`.
   - **Test 3 (Tách Gallery EXIF vs MediaEditor Watermark):** Đặt tên Watermark riêng khác `Model` (kể cả ký tự Unicode như `Sony α1` hoặc tên dài) → HyperOS Gallery (`com.miui.gallery`) hiển thị đúng `cleanModel` ở trang Chi tiết ảnh; bấm Chỉnh sửa (`com.miui.mediaeditor`) hiển thị đúng `waterName` từ `0x889E`, không có logo thừa, thu nhỏ chữ tên dài đẹp, và ảnh gốc không spoof vẫn giữ nguyên tên/logo gốc.
   - **Test 4 (Địa chỉ tiếng Việt & `micamedit`):** Chụp có địa chỉ ngắn/đầy đủ hoặc tọa độ GPS giả lập → mở Chỉnh sửa (`com.miui.mediaeditor`) không bị nhảy về tọa độ DMS hay tiếng Trung.
   - **Test 5 (`stripGps`):** Bật `stripGps` → sạch hoàn toàn GPS ở cả EXIF, Watermark lẫn `CLOUD_WATER` ZIP.
   - **Test 6 (Nâng cấp từ bản cũ):** Cài đè lên cấu hình `v2.0.46` → `syncLocalToRemote` đẩy đủ key mới và bảo toàn `TagMode.REMOVE`.
   - **Test 7 (Hiệu năng):** Thoát Camera vào lại bấm chụp ngay & mở menu Watermark liên tục 10 lần không khựng/jank.

---

## 9. Hướng dẫn Tích hợp sang dự án khác hoặc Vá APK trực tiếp (Smali / ROM Mod)

### 9.1. Tách Core Logic khỏi LSPosed
- **Giữ nguyên 100% (copy thẳng vào dự án đích):** Toàn bộ `model/*` (`SpoofConfig.kt`, `PresetRepository.kt`, `LensCatalogRepository.kt`, `OpticsResolver.kt`, `FocalLengthCalculator.kt`, `HardwareCameraProfiler.kt`), `hook/LocationResolver.kt` và toàn bộ logic tính toán trong `hook/ExifAntiCheckEngine.kt`.
- **Thay thế 3 điểm phụ thuộc LSPosed:**
  1. **Thay `RemotePreferences` (API 102):** Khi vá trực tiếp `MiuiCamera.apk` / `MediaEditor.apk` hoặc nhúng ROM mod (không có LSPosed), đổi nguồn đọc `SpoofConfig` sang:
     - `ContentProvider` có quyền `signature|privileged` (khuyên dùng cho ROM mod có priv-app cài đặt riêng), HOẶC
     - `Settings.System` / file JSON trong `/data/user/0/com.android.camera/files/cam_exif_config.json` (nếu tích hợp thẳng màn hình cài đặt vào trong `MiuiCamera.apk`).
  2. **Tạo lớp cầu nối tĩnh `CamExifBridge` để gọi từ Smali:** Biên dịch Tầng 1 + `LocationResolver` + `ExifAntiCheckEngine` + `CamExifBridge` thành một file `classesN.dex` phụ đặt trong APK đích, rồi chèn `invoke-static` tại các điểm đích ở Mục 4.1 & 4.2:
     ```smali
     # Ví dụ chèn cuối luồng ghi EXIF tại Lvf/b (MiuiCamera) trước khi lưu JPEG:
     invoke-static {p0}, Lio/github/camexifspoofer/bridge/CamExifBridge;->onApplyExif(Ljava/lang/Object;)V

     # Ví dụ chèn tại APP5 CLOUD_WATER ZIP (Lcom/xiaomi/cam/watermark/a;->J()[B):
     invoke-static {v0}, Lio/github/camexifspoofer/bridge/CamExifBridge;->onProcessCloudWaterZip([B)[B
     move-result-object v0
     ```
  3. **Gỡ phần đặc thù bản phát hành độc lập:** Bỏ `libxposed`, `META-INF/xposed/*`, `CamExifModule.kt`, `MediaEditorWatermarkHook.kt` và `util/BuildIntegrityChecker.kt` (vì APK vá sẽ ký bằng khóa riêng hoặc platform key của ROM).

### 9.2. Tuân thủ giấy phép GNU GPL-3.0
Khi tích hợp mã nguồn của **CamExifSpoofer (`Hook_cam_ximi`)** vào dự án khác, bản vá APK hoặc ROM mod phân phối công khai, cần giữ nguyên header `SPDX-License-Identifier: GPL-3.0-or-later`, thông báo bản quyền tác giả và công khai mã nguồn phần phái sinh tương ứng theo điều khoản **GNU GPL-3.0** (`LICENSE`).

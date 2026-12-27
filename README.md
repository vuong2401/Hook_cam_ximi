# CamExifSpoofer

[![LSPosed API](https://img.shields.io/badge/LSPosed_API-102-D32F2F?style=flat-square)](https://github.com/libxposed/api)
[![Android](https://img.shields.io/badge/Android-10%2B_%7C_HyperOS_1--3_(Android_13--17)-3DDC84?style=flat-square)](#yêu-cầu-hệ-thống--tương-thích)
[![Target](https://img.shields.io/badge/Scope-com.android.camera-FF6900?style=flat-square)](#cài-đặt--sử-dụng)
[![Build](https://img.shields.io/github/actions/workflow/status/vuong2401/Hook_cam_ximi/build.yml?branch=main&style=flat-square&label=CI%20Build)](https://github.com/vuong2401/Hook_cam_ximi/actions/workflows/build.yml)

**CamExifSpoofer** (`io.github.camexifspoofer`) là module **LSPosed chuẩn `libxposed` API 102** (`staticScope=true`, khóa phạm vi vào `com.android.camera`) giúp tùy biến siêu dữ liệu **EXIF** và đồng bộ **khung Leica / MIVI Watermark** trực tiếp ngay trong pipeline chụp ảnh của `MiuiCamera` — bảo toàn nguyên vẹn **UltraHDR GainMap** và khả năng **chỉnh sửa lại ảnh / watermark trong HyperOS Gallery (`micamedit`)**.

---

## Điểm nổi bật

### 1. Hook trực tiếp EXIF & Watermark thời gian thực
- **Cơ chế dò tìm 3 tầng (`DexResolver`):**
  1. **Fast-path Reflection (`< 1ms`):** Khớp chữ ký tức thời trên bản `MiuiCamera 6.8.002230.0` (`versionCode=680022300`).
  2. **Fingerprint Cache:** Lưu ánh xạ class/method vào `RemotePreferences` theo dấu vân tay thực của APK (`versionCode` + kích thước + `lastModified` + CRC `classes.dex`, có bộ đọc nhị phân AXML dự phòng).
  3. **Dynamic DexKit Scan (`DexKit 2.2.0`):** Tự động quét theo chuỗi neo ổn định khi cập nhật Camera; cô lập từng nhóm hook để thiết bị **Xiaomi / Redmi / POCO không có Leica** vẫn hạ cấp êm và hoạt động ổn định.
- **Khung Watermark sạch chuẩn Leica:**
  - Tự động gỡ bỏ biểu tượng/logo `XIAOMI` (`native_device_logo`, `mi_logo`) ở cả cây layout, JSON MIVI lẫn bước vẽ `Canvas` để chữ căn sát lề trái tự nhiên, **không còn khoảng trắng thừa**.
  - **Giữ nguyên chấm đỏ Leica (`native_leica_logo`)**, màu `Leica Authentic / Vibrant`, thông tin ống kính và bộ lọc màu.
  - Chống lặp tên hãng thông minh (ví dụ `Make="vivo"` + `Model="vivo X300 Ultra"` luôn in gọn `vivo X300 Ultra`), đồng thời cho phép đặt dòng chữ Watermark riêng độc lập với EXIF `Model`.
  - Hỗ trợ cả watermark chữ cổ điển (`SHOT ON ...`) trên các bản ROM không có Leica.

### 2. Bảo toàn UltraHDR & Chỉnh sửa trong HyperOS Gallery
- Không can thiệp phá vỡ cấu trúc `MPF`, `XMP hdrgm` hay chuẩn `ISO 21496-1` **UltraHDR GainMap**.
- Khi giữ tắt `stripXiaomiTags` (mặc định), module tự động đồng bộ tên thiết bị sạch vào `XiaomiProduct` (`0x9A00`) và `XiaomiAuxiliaryInfo` (`0x889E` / `APP4: XIAOMI_CUSTOMIZE`), giúp mở ảnh trong **HyperOS Gallery → Chỉnh sửa khung Watermark (`micamedit`)** vẫn giữ đúng tên máy đã giả lập thay vì bị nhảy về tên máy gốc.

### 3. Giả lập thông số Quang học & Công thức Tiêu cự vật lý
- Mặc định **Tắt** để giữ nguyên thông số quang học thật của từng ống kính.
- Khi **Bật**, ghi đồng bộ lên cả **EXIF** lẫn **khung Watermark**:
  - **Tiêu cự quy đổi 35mm (`FocalLengthIn35mmFilm`)** đi kèm bộ tính **Tiêu cự vật lý (`FocalLength`)** tự động theo 5 chế độ cảm biến: `Tự động (Smartphone)`, `Full-Frame (1.0x)`, `APS-C (1.5x)`, `Medium Format (0.79x)`, hoặc `Giữ ống kính gốc`.
  - **Khẩu độ (`FNumber`)** & **Tốc độ màn trập (`ExposureTime`)** tự động quy đổi sang giá trị phân số **APEX** tương ứng (`ApertureValue`, `MaxApertureValue`, `ShutterSpeedValue`).
  - **ISO (`1 – 65535`)** đồng bộ trên `ISOSpeedRatings`, `PhotographicSensitivity`, `ISOSpeed`, `RecommendedExposureIndex` (`SensitivityType = 3`), tương thích 100% với trình đọc 16-bit của HyperOS Gallery.

### 4. Quyền riêng tư & Tag EXIF mở rộng
- **Xóa sạch tọa độ GPS 3 lớp (`stripGps`):**
  1. Xóa toàn bộ 31 thẻ `GPS*` chuẩn EXIF.
  2. Chặn `Location` và lọc sạch chuỗi tọa độ DMS trên khung Watermark trực tiếp & metadata MIVI HAL.
  3. Làm sạch gói nén ZIP `userConfig.json` bên trong phân đoạn `APP5: CLOUD_WATER` và chặn lưu vị trí đệm vào `WmUserConfig` (ngăn rò rỉ tọa độ/địa chỉ ngầm khi mở lại ảnh bằng trình sửa Gallery).
- **6 Tag EXIF mở rộng:** Tùy biến theo 3 chế độ (`Giữ nguyên` / `Tùy chỉnh` / `Xóa tag`) cho `Software`, `LensMake`, `LensModel`, `Artist`, `Copyright`, `UserComment`.
- **Tùy chọn xóa dấu vết Xiaomi (`stripXiaomiTags`):** Gỡ `XiaomiProduct`, `themeCustomize`, `MakerNote`, `XiaomiComment` khi muốn ẩn hoàn toàn metadata đặc thù của Xiaomi.

### 5. Kho 157 Preset tích hợp sẵn & Trình chọn cây 3 cấp
- Hộp thoại chọn Preset phân cấp **`Nhóm thiết bị` → `Hãng` → `Thiết bị`** mượt mà (hỗ trợ nút `←` và vuốt Back hệ thống lùi từng bước), chuẩn hóa riêng **`Make` / `Model` đúng mã phần cứng EXIF thực tế** (như `SM-S948B`, `LAP-AL10`, `ILCE-1M2`, `NIKON Z 8`, `DC-S1RM2`…) tách biệt với **tên thương mại sạch trên Watermark**:
  - **Tự tạo (`Custom`):** Lưu nhanh cấu hình đang nhập thành preset cá nhân và quản lý/xóa trực tiếp.
  - **Điện thoại (10 hãng • 27 preset):** Apple, Samsung, Xiaomi, HUAWEI, HONOR, OPPO, OnePlus, realme, vivo, iQOO.
  - **Máy ảnh (8 hãng • 130 preset sắp theo phân khúc & đời máy):** Leica (M / SL / Q / D-Lux), Hasselblad (907X & CFV / X-Series), Sony (α1 / α9 / RX1R / FX / α7R / α7S / α7 / α7C / ZV / α6xxx), Canon (EOS R1 → R50 V), Nikon (Z9 → Z50II), Fujifilm (GFX / X-H / X-Pro / X-T / X100 / X-E / X-S / X-M5 / X half), Ricoh (GR IV / III / IIIx / II), Panasonic Lumix (S / GH / G9 / L).

### 6. Giao diện Material 3 Liquid Glass & Cá nhân hóa
- **Bố cục 4 Tab trực quan:** `Trang chủ` (tổng quan trạng thái giả lập, thẻ Quang học, thẻ GPS, kiểm tra LSPosed/Root & thông tin máy) • `Giả lập` • `Mở rộng` • `Cài đặt`.
- **Thanh điều hướng Kính lỏng (`LiquidGlassNavBar`):** Hỗ trợ cả chạm lẫn **kéo lướt ngang viên thuốc** với vật lý lò xo (`SpringAnimation`), phản hồi rung `CLOCK_TICK`, viền phản sáng specular và làm mờ nền thời gian thực (`RenderEffect` trên Android 12+); có thể chuyển về thanh gắn đáy tiêu chuẩn.
- **Ảnh nền tùy chỉnh kèm Trình cắt ảnh nội bộ:** Tự động chuẩn hóa chiều ảnh EXIF, tích hợp sẵn màn hình cắt ảnh toàn màn hình thuần Android `View` (kéo 1 ngón, zoom 2 ngón, double-tap đặt lại, lưới 3x3, khóa tỷ lệ 1:1 màn hình máy), hỗ trợ **Cắt lại** bất kỳ lúc nào cùng thanh trượt chỉnh độ mờ & độ tối lớp phủ.
- **Bộ máy màu `ThemeColorEngine` & Song ngữ VI / EN:** Đỏ Leica `#D32F2F` mặc định hoặc **Dynamic Color** theo hình nền hệ thống (Android 12+), chọn `Color Spec` (`2021` / `2025`), `Palette Style` (`Tonal Spot` / `Expressive`), Sáng / Tối, kiểm tra độ tương phản chữ theo chuẩn WCAG.
- **Ghi Logcat nền trực tiếp (`LogRecorderService`):** Bấm **Bắt đầu ghi log** → mở Camera thao tác → bấm **Dừng ghi log** để xem trước, chia sẻ hoặc xuất thẳng ra `Download/logcat_<ThiếtBị>_<VersionCode>_<GiờPhút>_<Ngày>.txt` (đã ẩn thông tin nhạy cảm/GPS). Đi kèm nút **Xóa cache DexKit** và tự động Force-Stop / mở lại Camera qua Root khi lưu cấu hình.

---

## Yêu cầu hệ thống & Tương thích

| Hạng mục | Yêu cầu |
| :--- | :--- |
| **Hệ điều hành** | Android 10+ (`minSdk = 29`, `compileSdk = 37`); tối ưu cho **HyperOS 1 / 2 / 3 (Android 13 – Android 17)** |
| **Framework** | **LSPosed** hỗ trợ chuẩn **`libxposed` API 102** |
| **Ứng dụng đích** | `com.android.camera` (`MiuiCamera` trên máy Xiaomi / Redmi / POCO có Leica lẫn không có Leica) |
| **Quyền Root (`su`)** | *Khuyến nghị (không bắt buộc)* — dùng để tự động khởi động lại Camera ngay khi bấm **Lưu & Áp dụng** và thu đầy đủ buffer logcat hệ thống |

---

## Cài đặt & Sử dụng

1. Tải file APK mới nhất tại mục [**Releases**](https://github.com/vuong2401/Hook_cam_ximi/releases) và cài đặt lên thiết bị.
2. Mở **LSPosed Manager** → bật module **CamExifSpoofer** → đảm bảo phạm vi (**Scope**) đã tích chọn **`Máy ảnh` (`com.android.camera`)**.
3. Mở ứng dụng **CamExifSpoofer**:
   - Kiểm tra hộp thoại / thẻ trạng thái xác nhận **LSPosed API 102: Đã kích hoạt**.
   - Sang tab **Giả lập** → bật công tắc tổng, chọn **Preset** (hoặc tự nhập `Make` / `Model` / `Watermark`) và tùy chỉnh quang học nếu muốn.
   - Sang tab **Mở rộng** nếu cần bật **Xóa tọa độ GPS** hoặc ghi đè các thẻ EXIF nâng cao.
4. Bấm **Lưu & Áp dụng ngay**:
   - Nếu đã cấp quyền **Root**, ứng dụng tự động dừng `com.android.camera`, dọn file đệm watermark MIVI cũ và mở lại Camera ngay lập tức.
   - Nếu chưa cấp quyền Root, hãy tự đóng hoàn toàn (Force Stop) ứng dụng Máy ảnh rồi mở lại để cấu hình có hiệu lực.

---

## Cấu trúc mã nguồn

```text
app/src/main/java/io/github/camexifspoofer/
├── CamExifApp.kt                      # Quản lý XposedService, đồng bộ RemotePreferences, ngôn ngữ & chủ đề
├── hook/
│   ├── DexResolver.kt                 # Fast-path reflection, fingerprint cache (AXML/CRC) & quét động DexKit
│   └── CamExifModule.kt               # Hook EXIF, cây giao diện Leica/MIVI Watermark, HAL JSON & APP5 CLOUD_WATER
├── model/
│   ├── SpoofConfig.kt                 # Cấu hình giả lập, chuẩn hóa ISO 16-bit & xử lý tên Watermark sạch
│   ├── FocalLengthCalculator.kt       # Quy đổi tiêu cự 35mm sang tiêu cự vật lý theo hệ số cảm biến
│   └── PresetRepository.kt            # 157 preset Điện thoại & Máy ảnh phân theo hãng/phân khúc + preset tự tạo
├── service/
│   └── LogRecorderService.kt          # Foreground Service ghi trực tiếp luồng logcat phục vụ gỡ lỗi
└── ui/
    ├── MainActivity.kt                # Giao diện chính 4 tab, Pre-flight check, lưu cấu hình & khởi động lại Camera
    ├── PresetPickerDialog.kt          # Hộp thoại chọn Preset cây 3 cấp có hiệu ứng chuyển trang & lùi từng bước
    ├── LiquidGlassNavBar.kt           # Thanh điều hướng Kính lỏng kéo lướt lò xo + RenderEffect blur (API 31+)
    ├── CropImageView.kt               # Custom View cắt ảnh nền thuần Android (pan, pinch-zoom, lưới 3x3)
    ├── BackgroundCropDialogFragment.kt# Màn hình cắt & cắt lại ảnh nền toàn màn hình theo tỷ lệ màn hình thực
    ├── ThemeColorEngine.kt            # Bộ sinh bảng màu Material 3 (2021/2025, Tonal Spot/Expressive, WCAG)
    └── LogExporter.kt                 # Tạo header chẩn đoán, xem trước, chia sẻ & lưu log vào MediaStore Downloads
```

---

## Build qua GitHub Actions

Dự án sử dụng **Android Gradle Plugin `9.1.1`**, **Gradle `9.3.1`**, **JDK `17`** và **Android SDK `37`** thông qua workflow [`.github/workflows/build.yml`](.github/workflows/build.yml):
- Tự động tăng `versionCode = 200 + run_number`, `versionName = 2.0.<run_number>`.
- Biên dịch `cam_exif_spoofer_<versionName>.apk`, tải lên Artifact và phát hành tự động sang GitHub Releases.

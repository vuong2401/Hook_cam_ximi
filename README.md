# CamExifSpoofer

[![License: GPL-3.0](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

**[🇻🇳 Tiếng Việt](#-tiếng-việt) • [🇬🇧 English](#-english)**

---

## 🇻🇳 Tiếng Việt

**CamExifSpoofer** là module **LSPosed (API 102)** giúp giả lập thông tin **EXIF** và đồng bộ **khung Watermark** ngay khi chụp ảnh, giữ nguyên chất lượng **UltraHDR GainMap** cùng khả năng chỉnh sửa ảnh/watermark trong Thư viện HyperOS (`micamedit`).

> [!IMPORTANT]
> Module này **chỉ dành riêng cho ứng dụng Máy ảnh gốc (`com.android.camera`) và Trình chỉnh sửa ảnh (`com.miui.mediaeditor`) trên HyperOS của Xiaomi, Redmi và POCO**. Không hỗ trợ GCam, ứng dụng camera bên thứ ba hay thiết bị của hãng khác. **Tuyệt đối không chọn `com.miui.gallery` trong Scope.**

### Tính năng chính
1. **Đồng bộ EXIF & Khung Watermark sạch:** Tách riêng công tắc tổng và công tắc giả lập thiết bị; tự động ẩn logo Xiaomi thừa, giữ nguyên chấm đỏ & màu Leica (trên máy có Leica), chống lặp tên hãng, tự thu nhỏ chữ tên máy dài và hỗ trợ đặt chữ Watermark riêng.
2. **Giữ trọn UltraHDR, EXIF chuẩn & Chỉnh sửa Thư viện (`micamedit`):** Bảo toàn UltraHDR GainMap / DCI-P3; giữ `XiaomiProduct` (`0x9A00`) đúng mã EXIF `Model` cho HyperOS Gallery, đồng thời đồng bộ tên Watermark riêng qua `XiaomiAuxiliaryInfo` (`0x889E`) để `com.miui.mediaeditor` chỉnh sửa không bị nhảy về tên máy gốc.
3. **Quang học thông minh, Auto-Lens Flagship & Anti-Check Engine:** Quét phần cứng Camera Native 3 tầng (`Camera2` + Root `dumpsys` + in-process), tự chọn ống kính Flagship phủ dải `14–600mm` cho 8 hãng máy ảnh (hỗ trợ khóa cứng `FIXED_LENS` + Digital Crop), đồng bộ toán học `ApertureValue`/`ShutterSpeedValue` (`SRATIONAL` cho phơi sáng `> 1s`)/`FocalLength`/`ISO (1–65535)`/`DigitalZoomRatio` giữa Watermark và EXIF, cùng tùy chọn ẩn thông số quang học trên khung ảnh.
4. **GPS, Địa chỉ Tiếng Việt & EXIF mở rộng (Tab Mở rộng):** Xóa sạch GPS ở 3 tầng (EXIF + Watermark + `CLOUD_WATER` ZIP), hoặc ghi đè tọa độ GPS tùy chỉnh (đồng bộ giờ UTC xác định) kèm dịch địa chỉ tiếng Việt có dấu / tiếng Anh 2 dòng **zero-blocking `0ms` Main Thread**, cộng 4 nhóm thẻ EXIF mở rộng & tùy chọn ẩn metadata đặc thù Xiaomi.
5. **Kho Preset Điện thoại & Máy ảnh 3 cấp:** Tích hợp sẵn nhiều mẫu điện thoại (10 hãng) và máy ảnh chuyên nghiệp (8 hãng) chuẩn hóa theo mã EXIF thực tế tách riêng tên Watermark sạch, kèm lưu/xóa preset tự tạo.
6. **Giao diện Stripe 60-30-10, Liquid Glass & Tiện ích:** Bố cục 4 tab phẳng không glow thừa, thanh điều hướng nổi hiệu ứng kính mờ, đặt & cắt ảnh nền tùy chỉnh ngay trong app, tùy biến màu động / Sáng – Tối, song ngữ Việt – Anh và trình ghi logcat nền trực tiếp.

### Yêu cầu hệ thống & Tương thích
- **Thiết bị & Ứng dụng đích:** **Chỉ hỗ trợ Camera gốc (`com.android.camera`) trên HyperOS của các dòng máy Xiaomi, Redmi và POCO.**
- **Phiên bản hệ điều hành:** Hỗ trợ **HyperOS 1 – HyperOS 4 (Android 13 – Android 17)**.
  - **Đã test thực tế:** Hoạt động ổn định trên **HyperOS 4 – Android 17** với 2 thiết bị **Redmi K90 Pro Max** và **Xiaomi 18 Pro Max**.
  - **Chưa test trực tiếp:** Các thiết bị chạy **HyperOS 1 – HyperOS 3 (Android 13 – Android 16)** (cơ chế DexKit hỗ trợ tự dò tìm động; nếu phát sinh lỗi có thể xuất log trực tiếp trong mục Cài đặt).
- **Yêu cầu nền tảng:** **LSPosed Framework (chuẩn `libxposed` API 102)**. Quyền **Root (`su`)** là tùy chọn (khuyến nghị để tự khởi động lại Camera ngay khi lưu cấu hình và thu đầy đủ logcat).

### Cài đặt & Sử dụng
1. Tải và cài đặt file APK mới nhất của module lên thiết bị.
2. Mở **LSPosed Manager** → bật **CamExifSpoofer** → tích chọn phạm vi (**Scope**):
   - **`Máy ảnh` (`com.android.camera`)** — bắt buộc.
   - **`Trình chỉnh sửa ảnh` (`com.miui.mediaeditor`)** — khuyến nghị để giữ đúng tên Watermark riêng khi chỉnh sửa ảnh trong HyperOS Gallery (**không** chọn `com.miui.gallery`).
3. Mở ứng dụng **CamExifSpoofer**, chọn **Preset** hoặc nhập cấu hình mong muốn tại tab **Giả lập** / **Mở rộng**.
4. Bấm **Lưu & Áp dụng ngay** (máy có Root sẽ tự khởi động lại Camera; nếu không cấp Root, hãy tự đóng hoàn toàn ứng dụng Máy ảnh rồi mở lại).

### Kiến trúc, Cộng tác & Tích hợp
- Xem tài liệu kỹ thuật đầy đủ (kiến trúc 3 tầng, sơ đồ luồng Mermaid, bản đồ hook `MiuiCamera` & `MediaEditor`, schema `SharedPreferences`, quy tắc chống jank và hướng dẫn tách lõi/vá Smali): **[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)**.

```text
app/src/main/java/io/github/camexifspoofer/
├── CamExifApp.kt   # Khởi tạo ứng dụng, kết nối XposedService & đồng bộ cấu hình
├── hook/           # DexKit resolver, hook EXIF/Watermark/GPS (camera & mediaeditor)
├── model/          # Cấu hình, phần cứng Camera Native, OpticsResolver, kho Lens & Preset
├── service/        # Dịch vụ chạy nền ghi logcat trực tiếp hỗ trợ gỡ lỗi
├── ui/             # Giao diện 4 tab Stripe 60-30-10, Liquid Glass, cắt ảnh nền & theme
└── util/           # Xác thực chữ ký APK chính chủ (BuildIntegrityChecker)
```

### ⚠️ Thông báo miễn phí / Free & Open Source Notice
**CamExifSpoofer** hoàn toàn **MIỄN PHÍ** và phát hành mã nguồn mở theo giấy phép **[GNU GPL-3.0](LICENSE)**.
- Nếu bạn phải trả tiền để mua ứng dụng này, **bạn đã bị lừa** — hãy yêu cầu hoàn tiền và tải bản chính chủ tại [GitHub Releases](https://github.com/vuong2401/Hook_cam_ximi/releases).
- Mọi hành vi phân phối lại bản sửa đổi mà **không công khai mã nguồn theo GPL-3.0** hoặc **xóa thông tin bản quyền tác giả** đều vi phạm giấy phép và sẽ bị yêu cầu gỡ bỏ (DMCA Takedown).

### 🔐 Xác minh bản chính chủ (Verify Official Release)
- Package Name: `io.github.camexifspoofer`
- Signing Certificate SHA-256: `32:E3:05:A9:14:7F:96:FD:EB:65:A1:88:56:27:1E:D6:0B:BA:B9:76:D8:02:88:B5:E3:EF:49:B7:0E:B2:44:F3`
- Đối chiếu mã SHA-256 của file `.apk` với tệp `checksums.txt` đính kèm trong mỗi bản Release.

---

## 🇬🇧 English

**CamExifSpoofer** is an **LSPosed (API 102)** module that spoofs **EXIF** metadata and synchronizes **Watermark frames** at capture time while preserving **UltraHDR GainMap** data and native editing support in HyperOS Gallery (`micamedit`).

> [!IMPORTANT]
> This module is **exclusively designed for the stock Camera (`com.android.camera`) and Media Editor (`com.miui.mediaeditor`) on HyperOS for Xiaomi, Redmi, and POCO devices**. It does not support GCam, third-party camera apps, or devices from other brands. **Never select `com.miui.gallery` in Scope.**

### Key Features
1. **Clean EXIF & Watermark Sync:** Independent master and device-spoof toggles; hides redundant Xiaomi logos, keeps the iconic red Leica dot & color profiles (on Leica devices), prevents duplicate brand prefixes, auto-scales long device names, and supports custom watermark text.
2. **UltraHDR, Accurate EXIF & Gallery Edit (`micamedit`) Preservation:** Keeps UltraHDR GainMap & DCI-P3 intact; keeps `XiaomiProduct` (`0x9A00`) strictly synced to EXIF `Model` for HyperOS Gallery details while syncing custom watermark names via `XiaomiAuxiliaryInfo` (`0x889E`) for `com.miui.mediaeditor`.
3. **Unified Optics, Flagship Auto-Lens & Anti-Check Engine:** 3-tier native hardware camera profiling (`Camera2` + Root `dumpsys` + in-process), automatic flagship lens matching across `14–600mm` for 8 camera brands (including `FIXED_LENS` Digital Crop), mathematical APEX/SRATIONAL/ISO (`1–65535`)/`DigitalZoomRatio` sync between Watermark and EXIF, plus an independent toggle to hide optical specs on watermarks.
4. **GPS Override, Localized Addresses & Extended EXIF:** One-tap 3-layer GPS stripping (EXIF + Watermark + `CLOUD_WATER` ZIP), or custom GPS coordinate spoofing (with deterministic UTC sync) and zero-blocking `0ms` Main Thread 2-line Vietnamese/English address resolution, plus 4 collapsible Extended EXIF groups and optional Xiaomi metadata stripping.
5. **3-Level Phone & Camera Preset Catalog:** Built-in catalog across 10 smartphone brands and 8 dedicated camera brands with authentic EXIF `Make`/`Model` separated from clean watermark text, plus custom preset save/delete support.
6. **Stripe 60-30-10 & Liquid Glass UI:** Flat, zero-glow 4-tab interface, floating frosted Liquid Glass navigation bar, in-app custom background picker & cropper, Dynamic Color / Light & Dark themes, Vietnamese / English localization, and a built-in live logcat recorder.

### System Requirements & Compatibility
- **Target Device & App:** **Exclusively for the stock Camera (`com.android.camera`) on Xiaomi, Redmi, and POCO devices running HyperOS.**
- **OS Support:** Supports **HyperOS 1 – HyperOS 4 (Android 13 – Android 17)**.
  - **Tested & Verified:** Tested on **HyperOS 4 – Android 17** on both **Redmi K90 Pro Max** and **Xiaomi 18 Pro Max**.
  - **Untested:** Devices running **HyperOS 1 – HyperOS 3 (Android 13 – Android 16)** have not been directly tested yet (dynamic DexKit resolution is built-in; use the in-app log recorder in Settings if issues arise).
- **Platform Requirements:** **LSPosed Framework (`libxposed` API 102)**. **Root (`su`)** access is optional (recommended for automatic Camera restart on save and full system logcat capture).

### Installation & Usage
1. Install the latest module APK on your device.
2. Open **LSPosed Manager** → enable **CamExifSpoofer** → select the module scope:
   - **`Camera` (`com.android.camera`)** — required.
   - **`Media Editor` (`com.miui.mediaeditor`)** — recommended to preserve custom watermark device names when editing photos in HyperOS Gallery (**do not** select `com.miui.gallery`).
3. Open **CamExifSpoofer** and pick a **Preset** or customize your desired fields under the **Spoof** / **Extended** tabs.
4. Tap **Save & Apply** (with Root granted, Camera restarts automatically; without Root, manually force-stop and reopen the Camera app).

### Architecture, Contributing & Integration
- Full technical handbook (3-layer architecture, Mermaid flow diagrams, `MiuiCamera` & `MediaEditor` hook maps, `SharedPreferences` schema, anti-jank invariants, and Smali/ROM-mod integration guide): **[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)**.

```text
app/src/main/java/io/github/camexifspoofer/
├── CamExifApp.kt   # App initialization, XposedService binding & preference sync
├── hook/           # Dynamic DexKit resolution and EXIF / Watermark / GPS hooks (camera & mediaeditor)
├── model/          # Spoof config, Native Hardware Profiler, OpticsResolver, Lens & Preset repositories
├── service/        # Background ForegroundService for live logcat recording
├── ui/             # Stripe 60-30-10 4-tab UI, Liquid Glass nav bar, image cropper & theme engine
└── util/           # Runtime signing certificate verification (BuildIntegrityChecker)
```

### ⚠️ Free & Open Source Notice (GNU GPL-3.0)
**CamExifSpoofer** is completely **FREE** and open-source software released under the **[GNU GPL-3.0](LICENSE)** license.
- If you paid money to purchase this app, **you have been scammed** — request a refund and download the official release from [GitHub Releases](https://github.com/vuong2401/Hook_cam_ximi/releases).
- Any redistribution of modified builds **without disclosing the source code under GPL-3.0** or **removing author copyright notices** violates the license and will be subject to a DMCA Takedown.

### 🔐 Verify Official Release
- Package Name: `io.github.camexifspoofer`
- Signing Certificate SHA-256: `32:E3:05:A9:14:7F:96:FD:EB:65:A1:88:56:27:1E:D6:0B:BA:B9:76:D8:02:88:B5:E3:EF:49:B7:0E:B2:44:F3`
- Verify the `.apk` file SHA-256 hash against the `checksums.txt` file attached to each GitHub Release.

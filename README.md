# CamExifSpoofer

[![License: GPL-3.0](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

**[🇻🇳 Tiếng Việt](#-tiếng-việt) • [🇬🇧 English](#-english)**

---

## 🇻🇳 Tiếng Việt

**CamExifSpoofer** là module **LSPosed (API 102)** giúp giả lập thông tin **EXIF** và đồng bộ **khung Watermark** ngay khi chụp ảnh, giữ nguyên chất lượng **UltraHDR GainMap** cùng khả năng chỉnh sửa ảnh/watermark trong Thư viện HyperOS (`micamedit`).

> [!IMPORTANT]
> Module này **chỉ dành riêng cho ứng dụng Máy ảnh gốc (`com.android.camera`) trên HyperOS của Xiaomi, Redmi và POCO**. Không hỗ trợ GCam, ứng dụng camera bên thứ ba hay thiết bị của hãng khác.

### Tính năng chính
1. **Đồng bộ EXIF & Khung Watermark sạch:** Tự động ẩn logo Xiaomi thừa để tên máy căn lề tự nhiên, giữ nguyên chấm đỏ & màu Leica (trên máy có Leica), chống lặp tên hãng và hỗ trợ đặt chữ Watermark riêng. Tự động quét mã bằng DexKit để tương thích cả máy có Leica lẫn không có Leica.
2. **Giữ trọn UltraHDR & Chỉnh sửa Thư viện:** Bảo toàn dữ liệu ảnh UltraHDR và đồng bộ metadata nội bộ giúp mở lại ảnh trong HyperOS Gallery vẫn sửa được khung Watermark mà không bị nhảy về tên máy gốc.
3. **Tùy chỉnh thông số Quang học:** Mặc định tắt để giữ thông số thật của ống kính. Khi bật, cho phép ghi đè tiêu cự (tự động quy đổi tiêu cự vật lý theo cảm biến), khẩu độ, tốc độ màn trập và ISO (`1 – 65535`) đồng bộ lên cả EXIF và Watermark.
4. **Quyền riêng tư & EXIF mở rộng:** Công tắc xóa sạch tọa độ GPS (trong cả EXIF lẫn dữ liệu ngầm của Watermark), tùy chỉnh/xóa 6 thẻ EXIF mở rộng (`Software`, `LensMake`, `LensModel`, `Artist`, `Copyright`, `UserComment`) và tùy chọn ẩn siêu dữ liệu đặc thù của Xiaomi.
5. **Kho Preset Điện thoại & Máy ảnh tích hợp sẵn:** Tích hợp sẵn nhiều mẫu điện thoại (Apple, Samsung, Xiaomi, HUAWEI, HONOR, OPPO, OnePlus, realme, vivo, iQOO) và máy ảnh chuyên nghiệp (Leica, Hasselblad, Sony, Canon, Nikon, Fujifilm, Ricoh, Panasonic Lumix) chuẩn hóa theo mã EXIF thực tế và tên Watermark sạch, kèm hỗ trợ lưu/xóa preset tự tạo.
6. **Giao diện Material 3 Liquid Glass & Tiện ích:** Bố cục 4 tab trực quan, thanh điều hướng nổi hiệu ứng Kính lỏng, đặt & cắt ảnh nền tùy chỉnh ngay trong app, tùy biến màu động / Sáng – Tối, song ngữ Việt – Anh và công cụ ghi log trực tiếp phục vụ gỡ lỗi.

### Yêu cầu hệ thống & Tương thích
- **Thiết bị & Ứng dụng đích:** **Chỉ hỗ trợ Camera gốc (`com.android.camera`) trên HyperOS của các dòng máy Xiaomi, Redmi và POCO.**
- **Phiên bản hệ điều hành:** Hỗ trợ **HyperOS 1 – HyperOS 4 (Android 13 – Android 17)**.
  - **Đã test thực tế:** Hoạt động ổn định trên **HyperOS 4 – Android 17** với 2 thiết bị **Redmi K90 Pro Max** và **Xiaomi 18 Pro Max**.
  - **Chưa test trực tiếp:** Các thiết bị chạy **HyperOS 1 – HyperOS 3 (Android 13 – Android 16)** (cơ chế DexKit hỗ trợ tự dò tìm động; nếu phát sinh lỗi có thể xuất log trực tiếp trong mục Cài đặt).
- **Yêu cầu nền tảng:** **LSPosed Framework (chuẩn `libxposed` API 102)**. Quyền **Root (`su`)** là tùy chọn (khuyến nghị để tự khởi động lại Camera ngay khi lưu cấu hình và thu đầy đủ logcat).

### Cài đặt & Sử dụng
1. Tải và cài đặt file APK mới nhất của module lên thiết bị.
2. Mở **LSPosed Manager** → bật **CamExifSpoofer** → tích chọn phạm vi (**Scope**) duy nhất là **`Máy ảnh` (`com.android.camera`)**.
3. Mở ứng dụng **CamExifSpoofer**, chọn **Preset** hoặc nhập cấu hình mong muốn tại tab **Giả lập** / **Mở rộng**.
4. Bấm **Lưu & Áp dụng ngay** (máy có Root sẽ tự khởi động lại Camera; nếu không cấp Root, hãy tự đóng hoàn toàn ứng dụng Máy ảnh rồi mở lại).

### Cấu trúc mã nguồn (Sơ lược)
```text
app/src/main/java/io/github/camexifspoofer/
├── CamExifApp.kt   # Khởi tạo ứng dụng, kết nối XposedService & đồng bộ cấu hình
├── hook/           # Dò tìm class/method động (DexKit) và can thiệp EXIF / Watermark
├── model/          # Dữ liệu cấu hình, tính toán tiêu cự vật lý & kho Preset thiết bị
├── service/        # Dịch vụ chạy nền ghi logcat trực tiếp hỗ trợ gỡ lỗi
└── ui/             # Giao diện Material 3, Liquid Glass, cắt ảnh nền & quản lý chủ đề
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
> This module is **exclusively designed for the stock Camera app (`com.android.camera`) on HyperOS for Xiaomi, Redmi, and POCO devices**. It does not support GCam, third-party camera apps, or devices from other brands.

### Key Features
1. **Clean EXIF & Watermark Sync:** Automatically hides redundant Xiaomi logos for clean text alignment, keeps the iconic red Leica dot & color profiles (on Leica devices), prevents duplicate brand prefixes, and supports custom watermark text. Uses dynamic DexKit scanning for both Leica and non-Leica builds.
2. **UltraHDR & Gallery Edit Preservation:** Keeps UltraHDR GainMap intact and syncs internal metadata so re-editing watermarks inside HyperOS Gallery retains the spoofed device name instead of reverting to the native model.
3. **Optical Parameter Overrides:** Disabled by default to preserve real lens optics. When enabled, overrides focal length (with automatic physical focal length calculation), aperture, shutter speed, and ISO (`1 – 65535`) across both EXIF and watermarks.
4. **Privacy & Extended EXIF:** One-tap GPS stripping (across both standard EXIF tags and embedded watermark payloads), `Keep / Custom / Remove` controls for 6 extended EXIF tags (`Software`, `LensMake`, `LensModel`, `Artist`, `Copyright`, `UserComment`), and an option to strip Xiaomi-specific metadata.
5. **Built-in Phone & Camera Presets:** Includes a wide collection of built-in smartphone presets (Apple, Samsung, Xiaomi, HUAWEI, HONOR, OPPO, OnePlus, realme, vivo, iQOO) and dedicated cameras (Leica, Hasselblad, Sony, Canon, Nikon, Fujifilm, Ricoh, Panasonic Lumix) with authentic EXIF `Make` / `Model` codes and clean watermark names, plus custom preset save/delete support.
6. **Material 3 Liquid Glass UI & Utilities:** Clean 4-tab layout, floating Liquid Glass navigation bar, in-app custom background picker & cropper, Dynamic Color / Light & Dark themes, Vietnamese / English localization, and a built-in live logcat recorder for troubleshooting.

### System Requirements & Compatibility
- **Target Device & App:** **Exclusively for the stock Camera (`com.android.camera`) on Xiaomi, Redmi, and POCO devices running HyperOS.**
- **OS Support:** Supports **HyperOS 1 – HyperOS 4 (Android 13 – Android 17)**.
  - **Tested & Verified:** Tested on **HyperOS 4 – Android 17** on both **Redmi K90 Pro Max** and **Xiaomi 18 Pro Max**.
  - **Untested:** Devices running **HyperOS 1 – HyperOS 3 (Android 13 – Android 16)** have not been directly tested yet (dynamic DexKit resolution is built-in; use the in-app log recorder in Settings if issues arise).
- **Platform Requirements:** **LSPosed Framework (`libxposed` API 102)**. **Root (`su`)** access is optional (recommended for automatic Camera restart on save and full system logcat capture).

### Installation & Usage
1. Install the latest module APK on your device.
2. Open **LSPosed Manager** → enable **CamExifSpoofer** → select **`Camera` (`com.android.camera`)** in the module scope.
3. Open **CamExifSpoofer** and pick a **Preset** or customize your desired fields under the **Spoof** / **Privacy** tabs.
4. Tap **Save & Apply** (with Root granted, Camera restarts automatically; without Root, manually force-stop and reopen the Camera app).

### Source Structure (Overview)
```text
app/src/main/java/io/github/camexifspoofer/
├── CamExifApp.kt   # App initialization, XposedService binding & preference sync
├── hook/           # Dynamic DexKit resolution and EXIF / Watermark hooks
├── model/          # Spoof configuration, physical focal math & device preset repository
├── service/        # Background ForegroundService for live logcat recording
└── ui/             # Material 3 UI, Liquid Glass controls, image cropper & theme engine
```

### ⚠️ Free & Open Source Notice (GNU GPL-3.0)
**CamExifSpoofer** is completely **FREE** and open-source software released under the **[GNU GPL-3.0](LICENSE)** license.
- If you paid money to purchase this app, **you have been scammed** — request a refund and download the official release from [GitHub Releases](https://github.com/vuong2401/Hook_cam_ximi/releases).
- Any redistribution of modified builds **without disclosing the source code under GPL-3.0** or **removing author copyright notices** violates the license and will be subject to a DMCA Takedown.

### 🔐 Verify Official Release
- Package Name: `io.github.camexifspoofer`
- Signing Certificate SHA-256: `32:E3:05:A9:14:7F:96:FD:EB:65:A1:88:56:27:1E:D6:0B:BA:B9:76:D8:02:88:B5:E3:EF:49:B7:0E:B2:44:F3`
- Verify the `.apk` file SHA-256 hash against the `checksums.txt` file attached to each GitHub Release.

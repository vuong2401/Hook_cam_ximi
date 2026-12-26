# CamExifSpoofer (LSPosed API 102)

Module LSPosed (chuẩn `libxposed` API 102, `staticScope=true` khóa cứng vào `com.android.camera`) giúp tùy chỉnh EXIF và khung Watermark Leica ngay tại thời điểm `MiuiCamera` chụp ảnh mà vẫn giữ nguyên **UltraHDR GainMap** và khả năng chỉnh sửa trong HyperOS Gallery.

## Tính năng chính
- **Hook trực tiếp pipeline EXIF & Watermark của `MiuiCamera`** (tự dò class/method obfuscate bằng **DexKit** + cache theo `versionCode`).
- **Đồng bộ tên thiết bị lên khung Watermark:** tự ẩn `deviceLogo` và chỉ in tên thiết bị gọn đẹp (không lặp brand), giữ nguyên logo Leica đỏ.
- **Công tắc tùy chỉnh thông số Camera:** mặc định tắt (giữ nguyên thông số thật); khi bật cho chỉnh tiêu cự, khẩu độ, tốc độ màn trập, ISO và in đồng bộ lên cả EXIF lẫn Watermark.
- **Giữ trọn hệ sinh thái Leica & Gallery:** mặc định giữ nguyên `Leica Authentic` và `micamedit`; có công tắc riêng để xóa dấu vết Xiaomi khi cần.
- **Bộ Preset đầy đủ:** iPhone 18 Pro Max, Xiaomi 17 Ultra by Leica / 18 Pro Max, OPPO Find X9 Ultra / X10 Pro Max, vivo X300 Ultra / X500 Pro Max, HUAWEI Pura 90 Pro Max / Mate 90 Pro Max, full dòng Leica (M/Q/SL/D-Lux), Hasselblad, Sony, Nikon, Canon, Fujifilm + lưu preset tự tạo.

## Build tự động trên GitHub Actions
Đẩy mã nguồn lên GitHub (`main`/`master`), workflow `.github/workflows/build.yml` sẽ tự động:
1. Đánh số phiên bản `1.(run_number - 1)`.
2. Build `cam_exif_spoofer_<version>.apk` và tạo **GitHub Release**.
3. Tự động gửi APK (hoặc báo lỗi kèm log) về Telegram nếu đã cấu hình Secrets `TELEGRAM_BOT_TOKEN` và `TELEGRAM_CHAT_ID`.

# Tool Tham Gia Tổng Tấn Công — Bản Android (APK)

Dự án Android Kotlin + OpenCV hoàn chỉnh, giữ nguyên toàn bộ logic nhận diện hình ảnh từ bản Windows (`Tool Tham Gia Tong Tan Cong.exe`).

## Đã tích hợp sẵn 9 mẫu ảnh nhận diện
Toàn bộ **9 file ảnh `.png`** đã được chép sẵn vào `app/src/main/assets/templates/`:
`tham_gia.png`, `tham_gia_2.png`, `tham_gia_2a.png`, `tham_gia_2b.png`, `nhan.png`, `xac_nhan.png`, `nut_x.png`, `nut_chat.png`, `chat_marker.png`.

## Cách 1: Build APK bằng GitHub Actions (không cần cài Android Studio)
1. Tạo 1 repository mới trên GitHub và tải toàn bộ thư mục `Tool-Thamgia-Android` lên.
2. Vào tab **Actions** → chọn workflow **Build Android APK** → bấm **Run workflow**.
3. Chờ ~3–5 phút rồi tải file **`Tool-Tham-Gia-Tong-Tan-Cong.apk`** ở mục **Artifacts** về cài lên điện thoại Android.

## Cách 2: Build APK bằng Android Studio (trên máy tính)
1. Mở **Android Studio** → **Open** → chọn thư mục `D:\Downloads\Tool-Thamgia-Android`.
2. Đợi Gradle tự đồng bộ (tự tải OpenCV `org.opencv:opencv:4.10.0`).
3. Chọn **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
4. File APK nằm ở `app/build/outputs/apk/debug/app-debug.apk`.

## Cách dùng trên điện thoại Android
1. Cài file APK (bật *Cho phép cài từ nguồn không xác định*).
2. Mở app → bấm **Bật** ở **Quyền Trợ năng** và **Hiển thị đè lên game**.
3. Bấm **BẮT ĐẦU** → bấm **Cho phép quay/chụp màn hình** (chọn *Toàn bộ màn hình* trên Android 14+).
4. Mở game vào mục **Chat** — thanh nổi sẽ hiện đè lên game để theo dõi trạng thái và bấm **DỪNG** bất cứ lúc nào.

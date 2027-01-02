# VlessServerless-Android

[English](README.md) | **Tiếng Việt**

Ứng dụng Android giúp triển khai một relay VLESS lên Cloudflare Worker **của chính bạn**, rồi kết nối qua [Magic V2Ray](#yêu-cầu) bằng Control API.

Ứng dụng chỉ lo phần cài đặt và điều khiển. Nó không tự chạy VPN; đường hầm nằm trong Magic V2Ray.

```
Điện thoại (Magic V2Ray) ── VLESS + WebSocket/XHTTP + TLS ──> Cloudflare Worker của bạn ──> Internet
```

## VLESS Encryption

Mỗi lần triển khai, app tạo một cặp khoá X25519 trên máy. Worker giữ khoá riêng dưới dạng secret và từ chối VLESS không mã hoá. Lớp này che nội dung VLESS trước thiết bị giải mã TLS đứng trước Worker, **không che được trước Cloudflare**, vì Cloudflare chạy mã và giữ khoá. Cần triển khai lại để bật. Client phải hỗ trợ VLESS Encryption (Xray-core).

Mã nguồn Worker nằm trong `worker/`. Bản build Gradle tự đóng gói nó thành `app/src/main/assets/worker.js` (cần Node 20+ trên máy chạy Gradle): tên biến cục bộ được rút gọn và comment bị xoá, nhưng không dồn về một dòng hay viết lại cấu trúc, vì kiểu khối mã bị "làm rối" như vậy có vẻ chính là dấu hiệu mà hệ thống quét lạm dụng của Cloudflare dành cho Worker proxy dựa vào. Không có bản dựng nào từ các nguồn này được commit, nên một bản checkout không hề chứa sẵn mã Worker có thể triển khai.

## Tính năng

- Link sub có cả node WebSocket và XHTTP. Deploy lại giữ nguyên UUID, trừ khi bạn chọn tạo mới.
- Triển khai Worker ngay trên điện thoại bằng Cloudflare API token.
- Kết nối và ngắt kết nối bằng một chạm, hiển thị trạng thái trực tiếp.
- Thêm node vào Magic V2Ray hoặc sao chép link `vless://`.
- Chế độ round robin: chọn một số hoặc tất cả node (mỗi Worker có WebSocket và XHTTP) để chia lần lượt kết nối. Cần Control API cấp 3.
- Tùy chỉnh địa chỉ máy chủ (domain hoặc IP) và Spoof SNI.
- Giao diện tiếng Anh và tiếng Việt.

## Yêu cầu

- Android 8.0 (API 26) trở lên.
- Magic V2Ray (`com.huskydg.magicv2ray`) hỗ trợ Control API cấp 2 trở lên.
- Một tài khoản Cloudflare. Gói miễn phí cho 100.000 request mỗi ngày.

## Bắt đầu

1. Cài Magic V2Ray và ứng dụng này.
2. Tạo [Cloudflare API token](https://dash.cloudflare.com/profile/api-tokens) có ít nhất quyền **Account → Workers Scripts: Edit**. Xem [hướng dẫn kèm ảnh](#lấy-api-token).
3. Dán token vào ứng dụng, kiểm tra rồi chọn tài khoản.
4. Nếu tài khoản chưa có subdomain `workers.dev`, hãy nhập một tiền tố.
5. Bấm **Dựng Worker & tiếp tục**, sau đó bấm nút nguồn để kết nối.

Bạn có thể đặt tên Worker trước khi dựng (mặc định: `web-app-` kèm 6 ký tự ngẫu nhiên). Nếu đã có Worker trùng tên, nó sẽ bị ghi đè. Đổi tên sẽ tạo Worker mới; hãy xóa Worker cũ trên Cloudflare nếu không dùng nữa. Để triển khai lại sau khi cập nhật, hãy bấm "Deploy lại Worker" trong Cài đặt.

## Lấy API token

Mở [trang API token](https://dash.cloudflare.com/profile/api-tokens), rồi làm theo các bước sau.

**1.** Mở trang API token rồi bấm “Create token”.

<img src="app/src/main/res/drawable-nodpi/token_step_1.jpg" width="360" alt="1">

**2.** Đặt tên, sau đó chọn mẫu “Edit Cloudflare Workers”.

<img src="app/src/main/res/drawable-nodpi/token_step_2.jpg" width="360" alt="2">

**3.** Bấm biểu tượng bút ở “Zone policy” và “Account policy” để chỉnh.

<img src="app/src/main/res/drawable-nodpi/token_step_3.jpg" width="360" alt="3">

**4.** Zone policy: chọn “All zones”.

<img src="app/src/main/res/drawable-nodpi/token_step_4.jpg" width="360" alt="4">

**5.** Account policy: chọn “All accounts”.

<img src="app/src/main/res/drawable-nodpi/token_step_5.jpg" width="360" alt="5">

**6.** Để trống phần lọc IP rồi bấm “Continue to summary”.

<img src="app/src/main/res/drawable-nodpi/token_step_6.jpg" width="360" alt="6">

**7.** Kiểm tra lại rồi bấm “Create Token”.

<img src="app/src/main/res/drawable-nodpi/token_step_7.jpg" width="360" alt="7">

**8.** Sao chép token ngay (chỉ hiện một lần) và dán vào app. Đừng chia sẻ token cho ai.

<img src="app/src/main/res/drawable-nodpi/token_step_8.jpg" width="360" alt="8">

Mẫu này cấp nhiều quyền hơn mức app cần. Muốn token hẹp hơn, hãy chỉ giữ **Account → Workers Scripts: Edit** và giới hạn ở tài khoản của bạn.

## Quản lý nhiều Worker

- **Thêm Worker / Xóa Worker** ở màn hình chính. Xóa sẽ xóa luôn script (và Durable Objects) trên dashboard Cloudflare. Mỗi Worker có tài khoản, token, UUID, khoá, cài đặt và tên hiển thị riêng.
- **Worker gom sub** (tuỳ chọn): một Worker nhỏ riêng trả về `/sub/<token ngẫu nhiên>` gồm mọi Worker với cả hai kiểu truyền. Tự cập nhật sau khi thêm, redeploy, xóa Worker và khi rời màn Cài đặt; bấm **Đồng bộ** để thử lại. Ai có link này đều dùng được tất cả Worker của bạn.
- **Số request** cần quyền **Account → Account Analytics: Read** cho token, template Workers không có sẵn quyền này. Hạn mức 100.000 request/ngày của gói Free tính chung cả tài khoản, reset lúc 00:00 UTC. Số liệu gần đúng.

## Cài đặt

| Mục | Ý nghĩa |
|---|---|
| Address | Domain hoặc IP để kết nối tới. Mặc định là domain Worker của bạn. |
| Path | Path của request. Mặc định: `/download`. Đổi path cần redeploy. |
| Kiểu truyền | `WebSocket` (mặc định) hoặc `XHTTP` (mode `packet-up`, HTTP/2, padding được ngụy trang trong cookie `_cid`). Worker nhận cả hai; cần redeploy một lần nếu Worker được deploy từ bản cũ. |
| Trang web dự phòng | Được Worker tải và trả về khi sai path hoặc UUID. Mặc định: `https://www.wikipedia.org/`. Đổi cần redeploy. |
| Spoof SNI | Domain dùng để giả SNI; cũng là đích kết nối khi Address là domain. Khi Address là domain, để trống nghĩa là dùng Address. Khi Address là IP, bắt buộc nhập domain, và ứng dụng vẫn kết nối tới IP. Không áp dụng khi giá trị trùng domain Worker. |
| Spoof method | Được truyền cho Magic V2Ray qua `spoofMethod`. Mặc định: `decoy222`. |

SNI thật và `Host` luôn là domain Worker.

## Hạn chế

- Worker chuyển tiếp TCP. UDP duy nhất được chuyển tiếp là DNS. Đây là giới hạn của nền tảng Cloudflare Workers, không phải thứ app này có thể khắc phục: Workers chưa có API để tự mở socket UDP ra một địa chỉ bất kỳ (chỉ mới có UDP chiều vào qua Spectrum, vào public beta tháng 12/2026 — giúp Worker *nhận* UDP, không giúp nó *gửi* UDP thay bạn). Cách khắc phục thật sự hiện nay là relay tới 1 server VLESS/Xray-core đầy đủ (có hỗ trợ UDP), điều mà app này không làm.
- Trên thực tế, điều này có nghĩa:
  - **Chạy tốt:** duyệt web bình thường, phần lớn app/game dùng TCP (ví dụ Minecraft: Java Edition), DNS.
  - **Không chạy được:** bất cứ thứ gì bắt buộc dùng UDP mà không có phương án dự phòng TCP — game cạnh tranh/thời gian thực (CS2, Valorant, Fortnite), Minecraft: Bedrock Edition, Roblox, và thoại trong game (Discord voice, VoIP trong game, WebRTC).
- Để vào các trang nằm sau Cloudflare, mặc định Worker đi qua **PROXYIP của bên thứ ba**. Bên vận hành có thể thấy thông tin kết nối (và cả nội dung nếu lưu lượng không mã hóa). Đặt biến `BACKUP_HOSTS` trên Worker để dùng máy chủ của riêng bạn.

## Quyền riêng tư và bảo mật

- API token, UUID và cài đặt được lưu mã hóa trên thiết bị (Android Keystore).
- Ứng dụng chỉ gửi token tới Cloudflare API.
- UUID và link `/sub/<UUID>` cho phép dùng relay của bạn. Đừng chia sẻ chúng.

## Build

Cần JDK 17, Node 20+ và Android SDK (compile SDK 37).

```bash
./build.sh
```

APK nằm trong `dist/`. Để ký APK, sao chép `MV2R_KEYSTORE.env.example` thành `MV2R_KEYSTORE.env` và điền đủ bốn giá trị. Nếu không có file này, APK sẽ không được ký. Đừng commit file đó.

Trên GitHub Actions, đặt nội dung file vào secret `MV2R_KEYSTORE_ENV`. Khi đó, push tag `v*` sẽ tạo release kèm APK đã ký.

## Cấu trúc dự án

| Đường dẫn (trong `app/src/main/java/com/huskydg/serverless/`) | Nội dung |
|---|---|
| `net/CloudflareClient.kt` | Cloudflare API và triển khai Worker |
| `net/VlessKeys.kt` | Cặp khoá VLESS Encryption |
| `net/HopUriBuilder.kt` | Tạo link `vless://` |
| `net/MagicV2Ray.kt` | Client cho Control API của Magic V2Ray |
| `data/SecureStore.kt` | Lưu trữ mã hóa |
| `ui/` | Các màn hình Jetpack Compose |

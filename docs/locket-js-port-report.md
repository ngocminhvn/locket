# Nghiên cứu và port locket.js sang Locket Android

Ngày 29/11/2026. `main` được cập nhật fast-forward từ `cf3efd3` lên `7eee6ee` trước khi sửa. Phạm vi triển khai gồm lời mời kết bạn đã gửi, caption và phần nghiên cứu filter/cài đặt thông báo. Rollcall, nhóm, tin nhắn, gửi moment qua chat, ẩn đã đọc và WebSocket chat nằm ngoài phạm vi.

## Đã triển khai

- **Lời mời đã gửi.** Màn Bạn bè mở danh sách cache theo tài khoản, đồng bộ qua Firestore Listen trong lúc màn hình hiện diện và trở về foreground. REST phân trang dùng khi listener gián đoạn. Tên, username và avatar dùng cache hồ sơ chung và `fetchUsers` theo lô tối đa 20 UID. Fallback đọc từng hồ sơ chỉ áp dụng cho UID chưa được lô giải quyết. Dữ liệu cache được đánh dấu khi chưa đồng bộ. Mục đang chờ biến mất khi Firestore xóa tài liệu tương ứng. Nút hủy gọi mutation gắn với tài khoản đang hoạt động, chờ ACK hợp lệ rồi đọc lại trạng thái; lỗi giữ nguyên hàng để có thể thử lại. Lời mời đang chờ chỉ thể hiện trạng thái pending từ danh sách server. Khi tài liệu biến mất, màn hình không gán lý do chấp nhận hoặc từ chối.
- **Thiết kế caption.** Mục **Tùy chỉnh** dùng bàn phím và emoji hệ thống, màu chữ hex, nền trong suốt hoặc mờ, một màu, gradient 2–3 màu, xem trước trực tiếp và lưu/sửa/xóa mẫu theo tài khoản trên thiết bị. Màu hỗ trợ `#RRGGBB` và `#RRGGBBAA`. Chế độ nền mờ dùng kiểu pill hiện hành của app, với chất liệu `ultra_thin` trong payload. Widget hỗ trợ màu chữ, nền đơn sắc, gradient và alpha cho caption `standard` và `static_content`.
- **Kho caption.** Hai catalog nguồn có 158 mục giống nhau, gồm 146 mục `static_content` và 12 mục thuộc loại khác. Kho dùng 146 mục tĩnh có ID riêng từ dữ liệu MIT, bao gồm các mẫu Android đã có. Có bảy danh mục, tìm kiếm bỏ dấu tiếng Việt và mục yêu thích cục bộ theo tài khoản. Sáu preset có ngày lễ cụ thể được hiện đúng ngày địa phương theo ID. Khoảng hiển thị của `autumn_2026` được chọn là 1/9–30/11/2026 vì nguồn chỉ ghi mùa và năm. Pager giữ nhóm mẫu nhanh và tối đa một vị trí dành cho mẫu vừa chọn. Luồng gửi ảnh/video vẫn tạo tối đa một overlay.
- **Tổ chức API.** `FriendsApi` phụ trách truy vấn danh sách outgoing qua REST. Facade hiện tại giữ API public, dùng chung OkHttp, refresh token, cache hồ sơ, Firestore transport và logic xác nhận xóa. Phần render và lifecycle nằm trong Kotlin. Công việc này chưa có phép đo nào cho thấy cần chuyển các xử lý mới sang Rust. Việc tách rộng các nghiệp vụ khác được hoãn.

## API và bằng chứng

| Hạng mục | Đối chiếu và trạng thái |
| --- | --- |
| `GET /v1/projects/locket-4252a/databases/(default)/documents/users/{uid}/outgoing_friend_requests` | Đường dẫn Listen có trong đặc tả Android. Cả hai nguồn đọc collection và dùng ID cuối của `Document.name` làm UID đích. REST đọc `documents[].name` và theo `nextPageToken`. Quyền truy cập, ID tài liệu và hành vi xóa khi chấp nhận/từ chối cần xác nhận bằng hai tài khoản được phép. |
| `fetchUsers` | Envelope `{"data":{"user_uids":["<UID>"]}}`. Android hiện có ghi nhận giới hạn lô live và các trường `uid`, `first_name`, `last_name`, `username`, `profile_picture_url`. Đợt này dùng lại đường gọi có sẵn. |
| `deleteFriendRequest` | Envelope cho cancel `{"data":{"user_uid":"<UID đích>","direction":"outgoing"}}`. Đặc tả Android ghi nhận tên trường và endpoint dùng cho lời mời gửi/nhận; giá trị `outgoing` và hình dạng ACK cho thao tác này cần kiểm thử live. Transport yêu cầu HTTP thành công và logic hiện có yêu cầu application status 2xx, từ chối lỗi trong envelope. UI lấy trạng thái hàng từ snapshot. |
| `postMomentV2` và caption | Dùng schema Android hiện tại với `overlay_type=caption`, `overlay_id`, `alt_text` và `data` gồm `type`, `text`, `text_color`, `max_lines`, `background`, `icon`, `payload`. Caption tùy chỉnh dùng `caption:standard`. Dữ liệu trong suốt dùng một màu `#00000000`; nền mờ dùng mảng màu rỗng và `material_blur=ultra_thin`. Preset giữ nguyên ID `static_content` từ nguồn MIT. Kotlin và Rust sẵn có giải mã màu RGBA; cần xác minh server giữ màu, alpha và ID, cùng cách app Locket chính thức hiển thị chúng. |
| `poll`, `color_palette`, `star_sign`, `locket_count`, `colors` | Catalog có ID và type. `star_sign` đã được nhận diện khi parse caption. Nguồn tham khảo chỉ có metadata và builder overlay tổng quát, chưa chứng minh cấu trúc payload vote, đồng bộ lựa chọn, nguồn bảng màu, cung hoàng đạo, ý nghĩa count hoặc cách render/tương tác trên app gốc. Chưa thêm mục gửi các loại này. |
| `getFilters` | Hai nguồn gọi callable với `{"data":{}}` và trả `result.data` nếu có. Chưa thấy fixture phản hồi, LUT, shader, manifest tài nguyên hoặc lời gọi apply filter để phân biệt xử lý thiết bị và máy chủ. Chưa thêm filter vào camera. Cần response đã khử định danh, gồm ID, loại, version, định dạng, tham số màu hoặc tài nguyên nếu có, và thử render preview so với ảnh xuất. Nếu hiệu ứng là LUT/matrix phía thiết bị, kiểm tra GPU/CameraX với cùng pipeline màu trước khi bật; đo thời gian chụp, dropped frames, nhiệt và chất lượng đầu ra. |
| `setClientData` | locket.js và locketlam có biến thể `{"data":{"client_data":{"push_notifications_enabled":true}}}` không chứa version iOS. Đặc tả Android liệt kê trường khác. Chưa xác minh server chấp nhận đường dẫn/kiểu boolean này cho Android hoặc có tác động gì đến push đã đăng ký. Chưa thêm ghi server. Khi kiểm thử trên tài khoản riêng, đọc quyền thực tế qua trạng thái thông báo cấp app và quyền runtime trên Android 13 trở lên, so sánh ở cả hai chiều bật/tắt, kiểm tra push hiện có. |

Các nguồn đã đối chiếu gồm [locket.js 090c518](https://github.com/hmk8386/locket.js/tree/090c518d809dc7cac48571c8fddf45db8d02ff76), [locketlam 1cc48f8](https://github.com/leanhminh2104/locketlam/tree/1cc48f80a3ad59e1ecbecacbd5358af6f03b55b5), [đặc tả Android](Locket-API-Spec-1.247.3.md), [đặc tả JSON](locket-api-1.247.3.json), [Rust Core](rust-core.md), [nghiên cứu locketlam](locketlam-integration.md) và [thử nghiệm FCM](experimental-fcm.md). Mã từ locket.js được dùng làm tài liệu tham khảo. Asset tĩnh lấy từ locketlam với đầy đủ giấy phép MIT trong app.

## Kiểm thử cần làm trên thiết bị

1. Dùng hai tài khoản được phép để gửi, hủy, chấp nhận và từ chối. Kiểm tra Firestore Listen và REST cùng cho kết quả sau khi ngắt mạng, khởi động lại và đổi tài khoản. Kiểm tra hủy lỗi giữ đúng hàng.
2. Gửi ảnh/video với caption thường, trong suốt, một màu, gradient 2/3 màu, emoji và preset tĩnh tiêu biểu. So sánh màn xem trước, feed, widget và Locket chính thức. Kiểm tra có đúng một overlay, không xuất hiện hai caption, màu đủ tương phản và lưu/sửa/xóa mẫu đúng tài khoản.
3. Thu phản hồi đã khử thông tin riêng tư từ các API chưa xác minh ở trên trước khi triển khai phần phụ thuộc schema hoặc hiệu ứng máy chủ.

## Hiệu năng và rủi ro

- Các asset mới có tổng 12.238 byte thô và 5.961 byte dữ liệu khi đo bằng ZIP deflate. Chưa đo dung lượng APK thành phẩm.
- Đọc catalog ngoài luồng UI và dùng danh sách lazy trong bảng chọn. Viên thuốc trong ảnh chỉ render overlay đang chọn. Caption không thêm network request.
- Outbox thêm một Firestore target khi màn Bạn bè hoạt động, dùng chung channel. Danh sách cache hiện ngay, hồ sơ lấy theo batch và cache xuyên phiên theo tài khoản. REST và reconnect phát sinh request khi listener gián đoạn. Hủy gửi một mutation và mở lại snapshot để đối chiếu trạng thái.
- Chưa đo CPU, RAM, pin hoặc traffic trên thiết bị. Rủi ro chính là quyền Firestore, ACK hủy, tương thích alpha/preset trên Locket chính thức và độ tương phản caption tùy chỉnh. Không có thiết bị ADB kết nối trong đợt kiểm thử.

## Commit và tệp thay đổi

- `3e5d30428dec58516349201522bf627bc8ba208e` và `1f3209e8c3ee7fe99e762408a76a964cf73dcce2` — `api/FriendsApi.kt`, `api/LocketApiClient.kt`, `ui/LocketViewModel.kt`, `ui/screens/FriendsScreen.kt`.
- `18a590d5de67d0cf23f14372d4e90bcd3ab5e2a5` — `ui/screens/CaptionLibrary.kt`, `CustomCaptionSheet.kt`, `DecorativeCaptionCatalog.kt`, `SendMomentScreen.kt`, `assets/caption-presets.tsv`, `assets/licenses/locketlam.txt`.
- `f46e765bd66469c8aa579b4158308c7aa71e2e7d` — `widget/WidgetCaptionRenderer.kt`.

## Kết quả kiểm thử

- `cargo test --manifest-path rust-core/Cargo.toml --locked` — 24 pass.
- `git diff --check` — pass. Đối chiếu asset xác nhận 146 ID tĩnh riêng biệt, đủ bảy danh mục và giá trị hex hợp lệ.
- Kotlin trên checkout chính dừng do dấu ngoặc kép thừa cuối `DeleteConfirmation.Policy.STATUS_2XX` trong `ChatActionsApi.kt:70`, có từ commit vừa pull `7eee6ee`. Theo phạm vi bỏ qua tin nhắn, bản bàn giao giữ nguyên file này.
- Kotlin trên worktree kiểm thử tách riêng tại `f46e765`, với đúng dấu ngoặc kép thừa được bỏ trong bản sao, đã pass `:app:compileDebugKotlin` và `:app:testDebugUnitTest` bằng JDK 17. Báo cáo JUnit ghi 73 pass, 3 skip, 0 lỗi trên 29 suite. Chưa có kết quả biên dịch sạch cho checkout chính.
- Các API, widget và giao diện chưa được thử live bằng tài khoản hoặc thiết bị. Chưa chạy R8, đóng gói APK hay GitHub Actions. Các commit được giữ cục bộ trên `main`.

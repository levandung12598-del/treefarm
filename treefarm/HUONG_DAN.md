# Tree Farm Bot (Fabric 1.21.11)

## Build
1. Cài JDK 21.
2. Trong thư mục này chạy `gradlew build` (Windows) hoặc `./gradlew build`.
3. Chép `build/libs/treefarm-1.0.0.jar` và Fabric API vào thư mục `mods`.

## Dùng
- `/treefarm start`, `/treefarm stop`. Lần start đầu tạo `config/treefarm.json`; sửa xong thì stop rồi start lại.
- Nhấn F3+P để tắt "tạm dừng khi mất focus". Cửa sổ game phải đang được chọn thì mới chặt được.
- Hotbar ô 1 = rìu, ô 2 = thức ăn, ô 3 = chai EXP. Tay phụ nên để trống.

## Cấu hình mua đồ
Mỗi bước là một lần bấm trong GUI:
- `name:Chữ trong tên ô`
- `item:minecraft:experience_bottle`
- `mending:minecraft:diamond_axe` (phải có Mending)
- Thêm `<=100k` để giới hạn giá (đọc giá dạng $ trong mô tả; không đọc được thì không mua).

Ví dụ (tên lệnh và nút tùy server, phải chỉnh lại):
```
"axeCommand": "ah mending diamond axe",
"axeSteps": ["mending:minecraft:diamond_axe<=100k", "name:Confirm"],
"xpCommand": "shop",
"xpSteps": ["name:Gear", "item:minecraft:experience_bottle", "name:Confirm"]
```
Nếu một bước sai, mod in ra các ô trong GUI để bạn sửa.

## Pay
Điền `payTarget`. Số tiền lấy từ tin nhắn bán, khớp theo `sellRegex`; hãy sửa cho đúng tin nhắn của server.
`payMax` là mức tối đa mỗi lần.

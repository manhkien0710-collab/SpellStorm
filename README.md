# Spell Storm

Game sinh tồn 2D góc nhìn từ trên xuống (Java 21 + LibGDX 1.13.1 / LWJGL3). Bạn điều khiển một pháp sư, kết hợp nguyên tố và chống lại các đợt quái trong thế giới có sông, cầu và tàn tích cổ.

![Spell Storm — Màn hình chính với ảnh bìa Pixel Art HD, menu và nút bật/tắt âm thanh](docs/screenshots/title-screen.png)

| Chiến đấu trên đồng cỏ | Khám phá và qua sông | Đối đầu Ancient Golem Overlord |
| :---: | :---: | :---: |
| ![Pháp sư dùng Firebolt chiến đấu trên đồng cỏ](docs/screenshots/gameplay-combat.png) | ![Pháp sư trên cầu gỗ bắc qua sông](docs/screenshots/gameplay-river.png) | ![Trận đánh với Ancient Golem Overlord tại tàn tích](docs/screenshots/gameplay-boss-arena.png) |

## Tải và chơi

Cần **Git**, **JDK 21** (đặt `JAVA_HOME` trỏ tới JDK 21 nếu máy cài nhiều phiên bản Java) và máy có hỗ trợ OpenGL để mở cửa sổ đồ họa. Mở terminal và chạy các lệnh sau:

```bash
git clone https://github.com/manhkien0710-collab/SpellStorm.git
cd SpellStorm
./gradlew run
```

Trên **Windows**, thay `./gradlew` bằng `.\gradlew.bat`. Lần đầu cần Internet để tải Gradle và thư viện. Khi cửa sổ game mở, chọn **Play** hoặc nhấn `Enter`.

### Build, kiểm thử và chạy Fat JAR

```bash
# Chạy toàn bộ 1.295 kiểm thử tự động JUnit 5 (headless, không cần màn hình/GPU)
./gradlew test --console=plain

# Build và đóng gói Fat JAR độc lập tại build/libs/SpellStorm-1.0.0-all.jar
./gradlew build
./gradlew clean build --console=plain

# Kiểm tra nạp đủ 76 tài nguyên runtime (texture, font, biome atlas, ảnh bìa, 27 SFX) ở chế độ headless
./gradlew run --args="--headless"

# Hoặc chạy trực tiếp Fat JAR bằng Java 21
java -jar build/libs/SpellStorm-1.0.0-all.jar --mode infinite --seed 20261115
```

Tùy chọn `--world-save <path>` lưu/nạp **world delta** cục bộ (ô địa hình sửa và vật cản đã phá) dưới định dạng JSON an toàn, giữ nguyên map `Gen 1` cũ và dùng thế giới `Gen 2` (cầu dọc rộng `160px` cho trùm) khi tạo map mới.

## Luật chơi

- **Sống sót càng lâu càng tốt.** Vừa di chuyển vừa tung phép để né đòn, tiêu diệt quái và đối đầu trùm **Ancient Golem Overlord**.
- **Nhặt ngọc kinh nghiệm** do quái rơi ra. Mỗi lần lên cấp, chọn một trong ba thẻ nâng cấp.
- **Chọn phép bằng `1`–`5`.** Game ghi nhớ hai nguyên tố vừa chọn. Nếu cặp đó có công thức, bạn tung phép kết hợp; với các cặp còn lại, game dùng phép của nguyên tố chọn sau cùng.
- **Vật phẩm tăng sức mạnh tạm thời trên bản đồ:**
  - `ARCANE_OVERDRIVE`: tăng `+80%` tốc độ bắn phép trong `5.0` giây.
  - `PIERCING_SURGE`: thêm `+2` lần xuyên mục tiêu cho đạn phép.
  - `ELEMENTAL_BURST`: tăng cường đạn đôi nguyên tố.
- **Âm thanh (27 hiệu ứng SFX `.ogg`):** Toàn bộ sự kiện chiến đấu và giao diện đều có âm thanh riêng qua `com.spellstorm.audio`: tung 5 phép cơ bản & 3 phép kết hợp, va chạm trúng đích theo nguyên tố, tiếng tù và khi trùm xuất hiện (`boss_spawn.ogg`), loạt đạn trùm (`boss_volley.ogg`) & khi hạ trùm (`boss_death.ogg`), nhặt ngọc kinh nghiệm tăng cao độ theo chuỗi, nhặt power-up, lên cấp (`level_up.ogg`), chọn thẻ nâng cấp và thao tác nút UI. Có thể bật/tắt tiếng nhanh bằng phím `M` (nút `SFX` ở màn hình chính) hoặc chỉnh âm lượng từng mức `10%` trong **Settings**.
- **Khi HP về 0**, lượt chơi kết thúc. Màn tổng kết hiển thị thời gian sống sót, số quái đã hạ và cấp độ đạt được.

## Điều khiển và tổ hợp phím

| Phím | Tác dụng |
| --- | --- |
| `W A S D` (`WASD`) hoặc phím mũi tên | Di chuyển 8 hướng |
| Di chuột, giữ chuột trái (`LMB`) | Ngắm và tung phép liên tục ở chế độ thủ công |
| `1` Lửa · `2` Băng · `3` Sét · `4` Gió · `5` Đất | Chọn nguyên tố nạp vào phép |
| `V` | Chuyển giữa bắn thủ công và tự động |
| `1`–`3`, rồi `Enter` hoặc `Space` | Chọn và xác nhận thẻ khi lên cấp |
| `P` hoặc `Esc` | Tạm dừng hoặc tiếp tục |
| `C` | Mở hoặc đóng sổ tay phép thuật |
| Cuộn chuột hoặc `+` / `-` | Thay đổi mức thu phóng camera |
| `F11` | Bật hoặc tắt toàn màn hình |
| `M` | Tắt hoặc bật nhanh âm thanh (Mute / Unmute SFX) |
| `R` | Chơi lại từ menu tạm dừng hoặc màn tổng kết |

### Phép cơ bản và 3 công thức kết hợp

- **5 phép cơ bản:** `1` **Firebolt** (thiêu đốt), `2` **Frost Shard** (làm chậm), `3` **Spark Arc** (sét lan), `4` **Gale Burst** (đẩy lùi), `5` **Boulder Slam** (sát thương nặng & đẩy lùi).
- **3 phép kết hợp** (nhấn hai phím nguyên tố không phân biệt thứ tự): `1 + 4` → **Firestorm**, `2 + 3` → **Frost Tempest**, `5 + 1` → **Magma Core**.

## Tham số dòng lệnh (CLI)

Các tham số chính có thể truyền qua `./gradlew run --args="..."` hoặc trực tiếp sau `java -jar build/libs/SpellStorm-1.0.0-all.jar`:

- `--headless`: Xác minh đủ 76 tài nguyên runtime và thoát với mã `0` không cần GPU.
- `--mode <infinite|tilemap>`: Chọn thế giới vô hạn streaming chunk (mặc định) hoặc bản đồ cố định `128x128`.
- `--seed <long>`: Đặt seed ngẫu nhiên cố định để tái lập trận đấu.
- `--scenario <name>`: Chạy kịch bản kiểm thử định danh (ví dụ `m5-boss`, `ss061-river-bridge-v2`).
- `--autoplay`: Tự động ngắm bắn và chọn thẻ nâng cấp khi chạy thử.
- `--screenshot <path>` và `--screenshot-at <sec>`: Chụp ảnh màn hình ra file PNG tại thời điểm `<sec>` giây.
- `--width <px>` và `--height <px>`: Đặt kích thước cửa sổ ban đầu (mặc định `1280x720`).
- `--debug`: Bật phím nóng và HUD chẩn đoán.

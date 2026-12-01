# Spell Storm

Game sinh tồn 2D góc nhìn từ trên xuống. Bạn điều khiển một pháp sư, kết hợp nguyên tố và chống lại các đợt quái trong thế giới có sông, cầu và tàn tích cổ.

![Pháp sư dùng Firebolt chiến đấu trên đồng cỏ](docs/screenshots/gameplay-combat.png)

| Khám phá và qua sông | Đối đầu Ancient Golem Overlord |
| :---: | :---: |
| ![Pháp sư trên cầu gỗ bắc qua sông](docs/screenshots/gameplay-river.png) | ![Trận đánh với Ancient Golem Overlord tại tàn tích](docs/previews/milestone3/ingame_m5_boss_arena.png) |

## Tải và chơi

Cần **Git**, **JDK 21** và máy có hỗ trợ OpenGL. Mở terminal và chạy các lệnh sau.

```bash
git clone --branch feature/infinite-world --single-branch https://github.com/manhkien0710-collab/SpellStorm.git
cd SpellStorm
./gradlew run
```

Trên **Windows**, thay lệnh cuối bằng `.\gradlew.bat run`. Lần đầu cần Internet để tải Gradle và thư viện. Khi cửa sổ game mở, chọn **Play** hoặc nhấn `Enter`.

## Luật chơi

- **Sống sót càng lâu càng tốt.** Vừa di chuyển vừa tung phép để né đòn, tiêu diệt quái và đối đầu trùm **Ancient Golem Overlord**.
- **Nhặt ngọc kinh nghiệm** do quái rơi ra. Mỗi lần lên cấp, chọn một trong ba thẻ nâng cấp. Vật phẩm tăng sức mạnh trên bản đồ chỉ có tác dụng tạm thời.
- **Chọn phép bằng `1`–`5`.** Game ghi nhớ hai nguyên tố vừa chọn. Nếu cặp đó có công thức, bạn tung phép kết hợp. Với các cặp còn lại, game dùng phép của nguyên tố chọn sau cùng.
- **Khi HP về 0**, lượt chơi kết thúc. Màn tổng kết hiển thị thời gian sống sót, số quái đã hạ và cấp độ đạt được.

## Điều khiển và tổ hợp phím

| Phím | Tác dụng |
| --- | --- |
| `W A S D` hoặc phím mũi tên | Di chuyển |
| Di chuột, giữ chuột trái | Ngắm và tung phép liên tục ở chế độ thủ công |
| `1` Lửa · `2` Băng · `3` Sét · `4` Gió · `5` Đất | Chọn nguyên tố |
| `V` | Chuyển giữa bắn thủ công và tự động |
| `1`–`3`, rồi `Enter` hoặc `Space` | Chọn và xác nhận thẻ khi lên cấp |
| `P` hoặc `Esc` | Tạm dừng hoặc tiếp tục |
| `C` | Mở hoặc đóng sổ tay phép thuật |
| Cuộn chuột hoặc `+` / `-` | Thay đổi mức thu phóng |
| `F11` | Bật hoặc tắt toàn màn hình |
| `R` | Chơi lại từ menu tạm dừng hoặc màn tổng kết |

**Ba phép kết hợp** gồm `1` rồi `4` → **Firestorm**, `2` rồi `3` → **Frost Tempest** và `5` rồi `1` → **Magma Core**. Có thể nhấn hai phím theo thứ tự ngược lại.

# MA.1 rev4 Style Brief — Sửa nền có mục tiêu, giữ 4 props `rev3`, đồng bộ metadata

- **Tài liệu gốc:** `docs/handoffs/ANTIGRAVITY_MAP_ART_REV3_FOLLOWUP.md` & `docs/reviews/CODEX_MAP_ART_MA1_REV3_REVIEW.md`
- **Tham chiếu mỹ thuật:** `docs/previews/map_art_pass/ma1/art_direction/forest_tundra_direction.png`
- **Base kỹ thuật:** F.1 `1270a95660affc8ad5d76e30506d5fe1880cc361`
- **Props giữ nguyên từ `rev3` (tái sử dụng nguyên pixel & palette, KHÔNG vẽ lại):**
  - `forest_canopy_tree` (`48×64`, pivot `[24, 64]`)
  - `forest_moss_stump` (`32×32`, pivot `[16, 32]`)
  - `tundra_frost_monolith` (`48×44`, pivot `[24, 44]`)
  - `tundra_frost_scrub` (`36×32`, pivot `[18, 32]`)

---

## 1. Đính chính tài liệu `rev3` (không sửa file `rev3` cũ)

1. **Số mảnh transition ở `rev3`:** Bảng trong `rev3/STYLE_BRIEF.md` ghi nhầm `10 mảnh/biome`; thực tế `rev3/forest_transitions.json` và `rev3/tundra_transitions.json` (cũng như `manifest.json` và `atlas.json`) đều có **12 frames/biome** (`4` cạnh + `4` góc ngoài + `4` góc lõm `inner_*`).
2. **Thứ tự frame trong `rev3/manifest.json`:** `rev3/manifest.json` từng liệt kê `edge_n, edge_e, edge_s, edge_w`, trong khi source JSON và `atlas.json` lại xếp `edge_n, edge_s, edge_w, edge_e`. Ở **`rev4`**, cả source JSON, atlas và `manifest.json` đều khóa thống nhất theo thứ tự chuẩn chiều kim đồng hồ:
   `edge_n, edge_e, edge_s, edge_w, corner_nw, corner_ne, corner_sw, corner_se, inner_nw, inner_ne, inner_sw, inner_se`, đồng thời ghi rõ `index` và `rect` thực của từng frame trong `rev4/manifest.json`.
3. **Đính chính mô tả nền `rev3`:** Trên `rev3`, ba tile nền chính có perimeter chỉ gồm đúng một màu phẳng (`#467034` / `#4b414f`) với >88–95% diện tích một màu. Cách nói “mảng sáng/tối phủ ngang qua biên” ở `rev3` là không chính xác; ở `rev4`, từng tile nền thực sự có **nhiều mảng vật liệu xuyên biên** (các dải màu liên tục giao cắt cạnh `x=0/31` và `y=0/31` để kiểm chứng trực quan lẫn số liệu biên nhiều màu).

---

## 2. Thiết kế lại nền Forest & Tundra cho `rev4`

### Mục tiêu thị giác
- Chuyển từ nền phẳng 1 màu + stamp `2–3px` rời rạc sang **mảng vật liệu cỡ lớn/trung bình (`8–24px`) có chuyển sắc biên mềm (dải màu trung gian)**, tương phản thấp hơn hẳn nhân vật (`Wizard`, `Melee Fiend`) và phép thuật (`Firebolt`, `Ice Bolt`).
- Không giữ cả 4 cạnh tile chỉ dùng 1 màu; thay vào đó chia cạnh thành các **dải vật liệu liên tục giao nhau tại ranh giới chung** (`base`, `var1`, `var2` khớp pixel giao cắt qua cạnh mà vẫn tạo mảng nối đa tile tự nhiên khi đặt kề nhau trong `3×3` hỗn hợp).
- **Forest:**
  - `forest_ground_base` (`32×32`): Thảm rêu olive phân mảng mềm (`#365d32` / `#446e34` / `#55803a`) đan nhẹ mảng đất ẩm trung gian (`#475230` -> `#4a392c`) đi xuyên qua các cạnh nối, không còn bề mặt 95% một màu phẳng.
  - `forest_ground_var_leaves` (`32×32`): Mảng đất mùn rừng (`#392b22` / `#4a392c` / `#5b4636`) viền rêu chuyển sắc mềm `#475230`, tụ cụm lá mục cam nâu tự nhiên (`#8f4f27` / `#b86c31` / `#d68d41`) — nối tiếp dải đất/rêu qua cạnh với `base`.
  - `forest_ground_var_moss_ferns` (`32×32`): Mảng rêu sáng ẩm (`#55803a` / `#6c9640`) kèm khóm dương xỉ xanh rừng & hòn đá rêu nhỏ, vẫn khớp các dải nối đa màu tại ranh giới với `base`/`var_leaves`.
  - `forest_loam_fill` (`32×32`): Đất mùn rừng phân vùng rộng êm mắt (`#392b22` / `#4a392c` / `#5b4636`) cho vùng chiến đấu trung tâm, thêm vài vệt lá rụng nhỏ.
- **Tundra:**
  - `tundra_ground_base` (`32×32`): Đất permafrost nâu-tím trầm phân mảng tự nhiên (`#3c3242` / `#4c4150` / `#5c4f5e`) giao cùng mảng đất phủ sương mờ (`#585569` -> `#68708a`) vắt qua cạnh nối, tránh biến thành chấm trắng trên nền tím.
  - `tundra_ground_var_frost` (`32×32`): Mảng băng/tuyết sương rộng có mép tan loang mềm qua sắc chuyển `#585569` -> `#68708a` -> `#7a84a1` -> `#909cb8` -> `#a8b4cf` (giới hạn sáng để **Ice Bolt** trắng-lam vẫn nổi bật).
  - `tundra_ground_var_lichen` (`32×32`): Cụm địa y bạc hà nhạt (`#4a5c5c` / `#65807b` / `#85a198`) mọc bám bên vệt đất sương và khóm cỏ vàng khô (`#7a643f` / `#a18752` / `#baa166`).
  - `tundra_frost_path_fill` (`32×32`): Mặt đất nện lạnh phân mảng rộng dịu (`#2c2533` / `#3c3242` / `#4c4150`) cho khoảng trống chiến đấu.
- **Transitions đại diện (`12` mảnh/biome, thứ tự N-E-S-W đồng bộ source/atlas/manifest):** Mép lồi/lõm tự nhiên lấy mẫu trực tiếp từ nền `rev4` mới (nhiều mảng màu qua biên) để vùng tiếp giáp với clearing và đường biên `Forest↔Tundra` hòa hợp hoàn chỉnh.

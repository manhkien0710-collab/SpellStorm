# MA.1 rev3 Style Brief — Chuyển hướng mỹ thuật từ ảnh tham khảo xuống Pixel Native

- **Tài liệu định hướng:** `docs/handoffs/ANTIGRAVITY_MAP_ART_REWORK.md` & `docs/reviews/CODEX_MAP_ART_MA1_REVIEW.md`
- **Ảnh tham khảo mỹ thuật (AI concept, chỉ dùng học hình khối & vật liệu):** `docs/previews/map_art_pass/ma1/art_direction/forest_tundra_direction.png`
- **Base kỹ thuật:** F.1 `1270a95660affc8ad5d76e30506d5fe1880cc361`
- **Tham chiếu game gốc (pixel gốc không chỉnh sửa):** `wizard_idle_frame0.png` (`32×32`), `melee_fiend.png` (`32×32`), `spell_fire.png` (`24×24`), `spell_ice.png` (`24×24`).

---

## 1. Ba lỗi cốt lõi của `rev2` cần xử lý triệt để ở `rev3`

1. **Nền lặp chấm nhỏ và rễ zigzag đều:** `rev2` rải nhiều đốm 2–4px tương phản rõ và nhánh rễ lặp giống nhau. `rev3` chuyển sang **mảng vật liệu lớn/trung bình (8–18px) độ tương phản dịu**, nối toroidal mềm qua biên 32×32, chi tiết lá mục/rêu/địa y dồn có chủ đích gần bờ chuyển và quanh gốc prop, giữ tâm khoảng trống chiến đấu thoáng mắt.
2. **Props `rev2` quá nhỏ và ít lớp hình khối:** Cây `32×48` bị hẹp ngang tương đương Wizard `32×32`, thiếu khối tán nhiều tầng và rễ bám; gốc rêu `24×24` và bụi cằn `24×20` chật chội khó tách cành. `rev3` tăng canvas prop hợp lý ở đúng mật độ `1px` của game (giữ nguyên collider gameplay khi tích hợp sau):
   - Forest Tree: `48×64`, pivot `[24, 64]` (~2× chiều cao Wizard, tán rộng nhiều cụm lá scallop + hốc tối + thân phân chạc + 5–6 rễ bám + dương xỉ chân gốc).
   - Forest Moss Stump: `32×32`, pivot `[16, 32]` (miệng cụt rỗng nứt vỏ + rêu rủ đậm + tầng nấm tai + rễ lan & lá dương xỉ).
   - Tundra Fractured Outcrop: `48×44`, pivot `[24, 44]` (phiến đá phân tầng nghiêng nhiều mặt phẳng góc cạnh + chỏm tuyết phủ vai đỉnh + đốm địa y cam cháy + đệm địa y xanh nhạt & cỏ khô chân đá).
   - Tundra Frost Scrub: `36×32`, pivot `[18, 32]` (bụi cành khô nâu tím uốn gió lộ cấu trúc nhánh thưa có chủ đích + nụ sương đầu cành + cỏ vàng khô & địa y sương chân bụi).
3. **Màu sắc đơn điệu & Tundra giống đá xám đơn sắc:** `rev2` Tundra chỉ là xanh-xám lạnh thuần; `rev3` đưa đúng bảng tương phản **đất permafrost nâu tím trầm (`#4f4654`–`#5e5463`) kết hợp mảng sương/tuyết tím xanh dịu (`#7b84a1`–`#b5c0d9`)**, còn Forest kết hợp **cỏ rêu olive ấm (`#4f6b33`–`#8ca648`) + đất mùn rừng ấm (`#4a3b2e`–`#695340`) + lá mục cam nâu**. Tất cả giữ độ sáng nền dưới actor/đạn để Wizard, Melee Fiend, Firebolt và Ice Bolt bật hẳn lên.

---

## 2. Quy chuẩn kỹ thuật & Bảng màu đề xuất riêng cho `rev3`

*(Không ghi đè `arcane_storm_palette.json` dùng chung ở vòng mẫu này; mọi pixel trong `rev3` được kiểm tra khớp chính xác với palette riêng của `rev3`.)*

- **Mật độ & lọc:** `32×32` tile nền; `TextureFilter.Nearest`; ánh sáng **Top-Left `135°`**; alpha **nhị phân `0/255`**.
- **Viền (Outline):** Nền & mảnh chuyển tiếp không có viền ngoài; props dùng viền chọn lọc `1px` màu `#14101a` ở biên ngoài, ranh giới khối bên trong tách bằng sắc độ đậm của chất liệu (tránh đường ink đen dày cắt vụn khối).
- **Chuyển hình khối từ ảnh tham khảo xuống native grid:**
  - *Tán cây Forest:* Không vẽ hình cầu trơn; chia 10 cụm lá tầng trên/giữa/dưới, mỗi cụm có mũ sáng vàng-olive (`#a4bd4f`/`#83a341`), thân lá xanh rêu (`#557a39`), viền răng lá scallop sang tối (`#345934` -> `#223d30`), và hốc bóng sâu xanh chàm (`#18292e`) dưới tán để tạo chiều sâu không gian.
  - *Đá Tundra:* Dựng 3 phiến đá phiến xếp nghiêng hướng ~30°, mặt phẳng cắt dứt khoát (mặt sáng `#7a7d99`, mặt đứng trung `#585a73`, khe nứt/mặt khuất `#3c3b52` -> `#262436`), đỉnh phẳng đội mảng tuyết (`#c9d4ea`/`#e6eef8`, mép dưới tuyết `#8a97ba`), điểm cụm địa y cam `#c2762a`/`#e39b3d` để tách chất liệu khoáng vs thực vật.

| Asset ID (`rev3`) | Biome | Canvas | Pivot | Vai trò & chất liệu |
|---|---|---|---|---|
| `forest_ground_base` | FOREST | `32×32` | `[16, 16]` | Nền chính thảm rêu olive xen đất rừng dịu (toroidal) |
| `forest_ground_var_leaves` | FOREST | `32×32` | `[16, 16]` | Biến thể lá mục cam-nâu rải thành cụm trên thảm rêu/đất |
| `forest_ground_var_moss_ferns` | FOREST | `32×32` | `[16, 16]` | Biến thể rêu dày, cỏ lá nhỏ & rễ mảnh hữu cơ |
| `forest_loam_fill` | FOREST | `32×32` | `[16, 16]` | Lối đi / khoảng trống đất mùn rừng dịu cho combat |
| `forest_transitions` (10 mảnh đại diện) | FOREST | `32×32` | `[16, 16]` | Cạnh N/E/S/W, góc NW/NE/SW/SE & inner NW/SE |
| `forest_canopy_tree` | FOREST | `48×64` | `[24, 64]` | Prop lớn: cây cổ thụ tán phân cụm, thân chạc & rễ bám đất |
| `forest_moss_stump` | FOREST | `32×32` | `[16, 32]` | Prop nhỏ: gốc cây rỗng phủ rêu, nấm tai & dương xỉ |
| `tundra_ground_base` | TUNDRA | `32×32` | `[16, 16]` | Nền chính đất permafrost nâu-tím trầm xen sỏi dịu (toroidal) |
| `tundra_ground_var_frost` | TUNDRA | `32×32` | `[16, 16]` | Biến thể mảng sương tuyết tím-xanh phủ loang hữu cơ |
| `tundra_ground_var_lichen` | TUNDRA | `32×32` | `[16, 16]` | Biến thể cụm địa y băng nhạt & cỏ khô thưa |
| `tundra_frost_path_fill` | TUNDRA | `32×32` | `[16, 16]` | Khoảng đất nện lạnh tối hơn cho khoảng combat |
| `tundra_transitions` (10 mảnh đại diện) | TUNDRA | `32×32` | `[16, 16]` | Cạnh N/E/S/W, góc NW/NE/SW/SE & inner NW/SE |
| `tundra_frost_monolith` | TUNDRA | `48×44` | `[24, 44]` | Prop lớn: khối đá phiến nứt nghiêng phủ tuyết & địa y cam |
| `tundra_frost_scrub` | TUNDRA | `36×32` | `[18, 32]` | Prop nhỏ: bụi cành khô uốn gió bám sương & cỏ khô chân gốc |

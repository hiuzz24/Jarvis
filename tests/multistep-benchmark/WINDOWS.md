# Bộ đo Windows

Bộ Windows riêng gồm 23 lệnh tiếng Việt gõ vào Orb thật của một candidate cô lập (`windows-cases.json`), chấm bằng cửa sổ và chữ thật trên màn hình, không bằng lời NEXA. Trong đó có 15 ca thường và 8 ca `heldout` chỉ để báo cáo, không dùng để chọn cách sửa. `moving-target` đo việc bấm một ô đang chạy.

```
python windows-bench.py selftest
python windows-bench.py run --live <candidate>/live --db nexa_cua_candidate_<tag> --runs 3 --out ketqua.jsonl
python windows-bench.py run --live <candidate>/live --db nexa_cua_candidate_<tag> --heldout --runs 3 --out kin.jsonl
python windows-bench.py score ketqua.jsonl
python windows-bench.py score kin.jsonl
```

- `falseDone`: NEXA báo xong nhưng màn hình không đạt. Mục tiêu là 0.
- `NOT_RECEIVED`: Orb chưa nhận được lệnh (ví dụ mất foreground vì người dùng đang gõ). Được gõ lại một lần, không tính đạt hay hỏng.
- `WINDOW_PLACE_UNKNOWN`: chưa chắc cửa sổ của app mở ở màn hình thử nên chưa chạy.

Theo quyết định của Owner ngày 26/12/2026, bỏ 7 ca Máy tính khỏi cả hai nhóm. Không cộng kết quả cũ hoặc ca phản ứng vào bộ này. Chỉ đo phản ứng khi chọn riêng `--only moving-target`. Vẫn phát hiện app ngoài yêu cầu mở nhầm khi chấm câu phủ định. Chỉ chạy khi Owner đã xác nhận máy yên và điều kiện hiển thị, dữ liệu thử đã được kiểm.

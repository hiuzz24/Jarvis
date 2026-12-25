# Bộ đo Windows

30 lệnh tiếng Việt gõ vào Orb thật của một candidate cô lập (`windows-cases.json`), chấm bằng cửa sổ và chữ thật trên màn hình, không bằng lời NEXA. 10 ca `heldout` chỉ để báo cáo, không dùng để chọn cách sửa. `moving-target` đo việc bấm một ô đang chạy.

```
python windows-bench.py selftest
python windows-bench.py run --live <candidate>/live --db nexa_cua_candidate_<tag> --runs 3 --out ketqua.jsonl
python windows-bench.py score ketqua.jsonl
```

- `falseDone`: NEXA báo xong nhưng màn hình không đạt. Mục tiêu là 0.
- `NOT_RECEIVED`: Orb chưa nhận được lệnh (ví dụ mất foreground vì người dùng đang gõ). Được gõ lại một lần, không tính đạt hay hỏng.
- `WINDOW_PLACE_UNKNOWN`: chưa chắc cửa sổ của app mở ở màn hình thử nên chưa chạy.

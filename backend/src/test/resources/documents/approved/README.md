# Approved document samples

Page images that printed documents must match (DEV-012 done-when). `PrescriptionPdfIT` renders the same sample data
through Gotenberg and fails if more than 0.5% of pixels differ.

| File | Template | Language | Approved |
|---|---|---|---|
| `prescription-v1-mr.png` | prescription v1, A5 | Marathi | Rendered by Gotenberg 8 in CI; **approved by the founder (GitHub gauravattal) in chat on 15-12-2026** |
| `prescription-v2-mr.png` | prescription v2, A5 (DEV-032) | Marathi | Rendered by Gotenberg 8 locally on 18-12-2026 and checked by the development agent; **approved by the founder on 20-12-2026** (the image was shared in chat) |

To change a layout: make a new template version, run CI, check the `document-samples` artifact by eye,
replace the image here and record who approved it in this table.

# Sanitized MP4/CENC byte oracle

These tiny synthetic files contain no downloaded media, account data or traffic.
All cases use the public fixture key `29292929292929292929292929292929`.

The `.clear.bin` files were produced on 2026-12-06 by executing the **unchanged**
`mp4Box` through `encryptedVideoSampleEntryFormat` functions extracted from
`v2@dbe3517:core/cmd/hongguotv/minireel.go` (lines 2146–2599), using Go's AES/CTR.
No Kotlin implementation was involved in generating expected bytes. The fixtures
exercise three samples in two chunks with an stsc transition, variable and
constant sample sizes, stco/co64, 8/16-byte IVs, HEVC/AVC/audio protection entry
patches, and full-file tail-moov handling. Kotlin verifies complete file identity
and arbitrary overlapping Range fragments against these outputs. Additional
NIST SP 800-38A F.5 vectors independently cover CTR offsets and carry.

SHA-256 of expected clear bytes:

| Fixture | SHA-256 |
| --- | --- |
| audio-stco-iv8 | `e65ce6bb6c67e5159576e6e330e3ed599d25acae0b741b6d7d985ad445790390` |
| avc-co64-iv16 | `5d615f986a47301ffafcc5f552610e3fa528721d395fd24d0e64b3da64481dbc` |
| hevc-stco-iv8 | `af13d76e2dfc4104e602c1cee69ab24446bbb499fe6d409a5876026358140fff` |
| hevc-tail-moov | `7682d3a985f0d438361d196e3efea110804d219bbf41cfed941dc0f7aa19b3dd` |

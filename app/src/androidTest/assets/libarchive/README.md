# RAR samples from libarchive's tests

RAR's own compression can only be produced with the proprietary `rar` tool, so these compressed archives are
libarchive's own test files (BSD-2-Clause, see `native/third_party/libarchive/COPYING`), decoded from
`libarchive/test/*.rar.uu` at libarchive 3.8.9:

- `rar4-compressed.rar`: `test_read_format_rar_compress_normal.rar` (RAR 4, compressed, with a link and a folder)
- `rar5-multiple.rar`: `test_read_format_rar5_multiple_files.rar` (RAR 5, four files)
- `rar4-encrypted.rar`: `test_read_format_rar4_encrypted.rar`

Comic books (CBR) for the tests are made on the device instead (`Fixtures.rar`, stored without compression).

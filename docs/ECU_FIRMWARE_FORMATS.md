# ECU firmware container inspection

ClydeVibe's calibration workbench performs read-only inspection of raw binary images and common record-oriented firmware containers.

## Supported record formats

- **Intel HEX**: validates byte counts and record checksums; handles data, EOF, extended segment/linear addresses, and start-address records.
- **Motorola S-record**: validates byte counts and one's-complement checksums; handles S0 headers, S1/S2/S3 data records, S5/S6 data-record counts, and S7/S8/S9 termination records.

For supported record files, the workbench reports record count, payload byte count, merged address segments, loaded address range, optional entry point, and overlapping address coverage. Malformed records, bad checksums, missing terminators, address overflow, data overlap, and record-count mismatches are flagged as invalid rather than silently repaired.

## Limits and safety

- Parsing is read-only; source files are never rewritten or normalized in place.
- The parser does not guess calibration axes, units, map dimensions, or ECU-specific semantics.
- It does not repair checksums or modify firmware images.
- It does not write to an ECU/TCU, bypass security access, or flash firmware.
- Parsing is bounded by record-count, line-length, and data-size limits.

Raw binary files continue to be identified by size, SHA-256, and header preview, with byte-level comparison available for two images. Structured record parsing supplements that workflow; it does not claim to identify a vehicle-specific calibration definition.

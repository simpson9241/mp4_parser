# MP4 Parser

Inspect the structure of an MP4 or fragmented MP4 from the command line. Follow a track from its codec metadata to the first bytes of a sample, or check where a new fragment starts on the decode timeline. The inspector runs on Java 21 with no external runtime dependencies.

## Quickstart

From the repository root, use a JDK 21 and Python 3.9+ on your PATH. Substitute `python3` for `python` where needed.

```sh
python build.py
java -jar build/mp4.jar fixtures/classic.mp4
java -jar build/mp4.jar --samples 1 fixtures/fragmented.mp4
python test.py
```

The build compiles with `javac --release 21` and creates a runnable JAR with sorted entries and fixed timestamps. Use the same JDK build for byte-for-byte comparisons. Only the JAR and a Java 21+ runtime are needed to inspect other files.

### Reading the output

This excerpt from `java -jar build/mp4.jar --samples 1 fixtures/fragmented.mp4` shows the first fragment.

```text
moof @796 size=112
  mfhd @804 size=16 v=0 flags=0x0 sequence=1
  traf @820 size=88
    tfhd @828 size=28 v=0 flags=0x20038 track=1 duration=4096 sampleSize=665 sampleFlags=16842752
    tfdt @856 size=20 v=1 flags=0x0 decodeTime=0
    trun @876 size=32 v=0 flags=0x205 samples=2 dataOffset=120 firstFlags=33554432
      runSample=1 size=665
mdat @908 size=687
```

Offsets after `@` are absolute byte positions. Sizes include headers. In this example the fragment uses a movie-fragment-relative base. Adding the run's data offset to 796 gives 916, the first byte after the 8-byte `mdat` header. The next fragment starts at decode time 8192. At the video track's `mdhd` timescale of 16384 ticks per second, that is 0.5 seconds.

For a classic file, look for `sample=` at the end of each `minf`. Each line includes the absolute byte offset, size, duration in track ticks, sync status and up to 16 bytes of hex. Table previews separate rows with commas and fields with slashes, in file order. An `stts` row of `4/4096` means four samples lasting 4096 ticks each.

| Argument | Behavior |
| --- | --- |
| `FILE` | One local, seekable file. Quote paths with spaces. |
| `--samples N` | Show up to N rows per table or run and N classic samples per track. Default 5, range 0–100. Use 0 for metadata only. |
| `-h`, `--help` | Print usage and exit. |

Exit codes are 0 for success, 1 for input or parsing errors and 2 for usage errors. Output streams as boxes are visited. Check the exit status before relying on a partial listing.

A `tfra` row gives time, movie fragment offset, traf number, trun number and sample number. The last three numbers use variable byte widths. Each `sidx` row labels the reference type, size, duration and stream access point (SAP) fields. Version 1 timestamps and durations are unsigned. Edit-list media times remain signed.

## Architecture

```mermaid
flowchart LR
    CLI[Main · arguments and exit codes] --> P[Parser · box boundaries]
    P -->|absolute reads| F[(Seekable file)]
    P -->|known metadata| D[Fields · typed values and rows]
    P -->|one stbl at a time| S[Samples · chunk and timing lookup]
    S -->|preview bytes| F
    D --> O[Indented report]
    S --> O
```

- **Parser** walks nested boxes within their parent bounds. It handles extended sizes and size-to-EOF boxes, retries partial reads and seeks past unknown payloads and media data.
- **Fields** reads movie, track, handler, edit and media headers, AVC configuration, sample tables, fragment defaults, runs, segment indexes and random access entries. The parser also identifies AVC and MPEG-4 audio sample entries.
- **Samples** joins `stsc`, `stco` or `co64`, `stsz`, `stts` and optional `stss` per track. Absolute offsets work whether `mdat` precedes or follows `moov`. Only the requested prefix is expanded. Sync sample numbers must be positive, strictly increasing and within the known sample count. Previews wait until the end of the media information box so references can precede or follow sample tables.

## Verification and fixtures

`python test.py` exercises the JAR with small files, malformed headers, oversized counts, signed offsets, nested bounds, constant-size samples and 64-bit offsets. A Java test channel returns one byte per read and simulates premature EOF. When `ffprobe` is on PATH, the suite also checks packet offsets, sizes, durations and sync flags for classic MP4, plus run sizes and keyframe decode times for fMP4. GitHub Actions installs FFmpeg to enable that check.

A temporary sparse file just over 4 GiB exercises an extended `mdat` and a `co64` seek beyond the 32-bit boundary. Use a sparse-capable temporary filesystem such as NTFS or ext4. The test explicitly enables sparse allocation on Windows before seeking, checks disk usage and removes the file on exit. Synthetic cases cover external references, fragment indexes, QuickTime version 2 audio fields, UUID headers, long URNs and unsigned 64-bit values.

The two checked-in files contain a synthetic blue frame sequence and, in the classic file, silence. These commands generated them with FFmpeg 6.0 and libx264. Encoder versions can change byte offsets, so run the regression suite against the committed fixtures.

```sh
ffmpeg -f lavfi -i color=blue:s=64x48:r=4:d=1 -f lavfi -i anullsrc=r=8000:cl=mono -t 1 -c:v libx264 -threads 1 -g 2 -bf 0 -c:a aac -movflags +faststart fixtures/classic.mp4
ffmpeg -i fixtures/classic.mp4 -map 0:v -c copy -movflags +frag_keyframe+empty_moov+default_base_moof fixtures/fragmented.mp4
```

Older commits retain the original large videos. Use a shallow clone to avoid downloading their history.

## Scope and limits

- This is a structural inspector. It does not decode media, decrypt tracks, validate every ISO BMFF rule or follow external data references. An external or unrecognized reference suppresses all local previews for that track, even if some entries are local. Metadata remains visible. Tables without a reference list assume local data.
- Unrecognized boxes are listed as opaque leaves. Codec-specific fields focus on AVC and MPEG-4 audio. QuickTime version 2 audio rate and channel count are tested with synthetic headers only. Compact `stz2` sizes and incomplete table sets do not produce classic sample previews.
- Fragment reports show explicit run fields and track defaults separately. They do not reconstruct packet positions or apply edit lists. Classic preview ranges are checked against file bounds, without verifying membership in an `mdat`.
- Limits are 32 nesting levels below the root, 100,000 boxes and 16 MiB per decoded metadata leaf. Large media payloads are skipped. File positions must fit a signed Java `long`.

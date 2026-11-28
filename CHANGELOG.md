# Changelog

## 0.2.0

Breaking changes:

- The Java package is `io.github.leawind.luau` now.
  Code that imported the previous package has to be updated.
- `LuauRuntime` is a utility class.
  The `getInstance()` accessor is gone, and its methods are called statically.
- The library is published to Maven Central as `io.github.leawind:luau`, with the native library of every supported platform inside the jar.
  The Minecraft mod is published as before.

Changes:

- Every type and member of the public API is documented, and the Javadoc is attached to the release.
- Compilation diagnostics carry the exact source range they refer to.
- Android is recognised as its own platform instead of being taken for Linux.
- The loader metadata names the project and describes it as a library for other mods.

## 0.1.1

- The Linux native libraries are built against glibc 2.28, so they run on older distributions than before.
- The native library is rebuilt when a compile definition changes, so the reported versions always match the jar.
- The mod declares its dependencies the way every mod loader reads them.
- The MSVC runtime is linked statically into the Windows library.

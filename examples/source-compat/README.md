# Reviewed source compatibility examples

- `legal-animation.m3u`: static extended-M3U pointing to the official Mux/hls.js Big Buck Bunny test stream, https://test-streams.mux.dev/. No commercial anime catalogs or scraping rules are bundled.
- `legal-animation.idjplugin`: reviewed conversion of that playlist; import as a **plugin bundle**, not a novel source or subscription. Native detail/play tested on both platforms. Its content is intentionally type `video` because the existing home UI does not list `live` plugins.

Regenerate the static plugin (Python standard library only):

```sh
python3 scripts/source-compat/m3u_to_idj.py examples/source-compat/legal-animation.m3u examples/source-compat/legal-animation.idjplugin --id com.idj.test.animation --name '公开测试动画 M3U'
python3 -m unittest discover -s scripts/source-compat -p 'test_*.py'
```

This is not a TVBox/JAR engine, HLS-playlist importer, dynamic M3U subscription, or Legado audio/video/RSS runtime. The converter rejects executable spiders, DRM settings, unsafe URLs/headers and HLS media/master playlists. Only trusted, legally usable entries should be converted and reviewed before installation.

The examples in this directory are restricted to legal public video/M3U conversion tests. No novel source, reader fixture, or private ranking subset is included.

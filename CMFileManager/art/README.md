# Icon sources

`ic_launcher.svg` is the CM 10.2 (Android 4.3) CM File Manager icon,
`res/drawable-xhdpi/ic_launcher.png` as 4.3 shipped it (92×92), redrawn as a vector on
the original's 92-unit grid. The rest are built from it:

- `ic_launcher_editor.svg`, `ic_launcher_settings.svg`: the same folder with the
  4.3 text lines and sliders.
- `ic_fso_folder.svg`: the same folder, empty, at 89%, as in 4.3.
- `ic_launcher_foreground.svg`: the adaptive launcher foreground on the 108-unit
  layer: the icon at 1.4 times the size that fits the shape whole, moved right
  and down so it runs off the right and bottom, with the panel carried straight
  down in place of its rounded bottom and shadow.

The PNGs in `res/` are exported from these: 48 units per 48 dp for the icons
(48, 72, 96, 144 and 192 px), 108 dp for the foreground (108 to 432 px). The
shadow uses an SVG blur, which Android vector drawables don't have, so the app
uses the PNGs. The build doesn't read this folder.

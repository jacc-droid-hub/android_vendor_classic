varying vec4 varColor;

void main() {
    float dist = ATTRIB_position.y * UNI_scaleSize;
    float angle = ATTRIB_position.x;

    float x = dist * sin(angle);
    float y = dist * cos(angle) * 0.8;
    float p = dist * 7.5;
    float s = cos(p);
    float t = sin(p);
    vec4 pos;
    pos.x = t*x + s*y;
    pos.y = s*x - t*y;
    pos.z = ATTRIB_position.z;
    pos.w = 1.0;

    pos.y = pos.y * 0.5;
    gl_Position = UNI_MVP * pos;
    // Whole pixels only: a fractional size flips between 1 and 2 pixels as the dot moves,
    // which shimmers. The dot's light goes into its brightness instead.
    float want = UNI_pixelScale;
    float pointSize = max(1.0, floor(want + 0.5));
    varColor = vec4(1.0, 1.0, 1.0, min(1.0, 0.5 * want * want / (pointSize * pointSize)));

    gl_PointSize = pointSize;
}
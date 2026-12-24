.pragma library

// Paths of the two halves of a token, see src/seam.h. `points` is along, across, along, across … Everything is measured in
// pixels; the line stands upright.

// Used until a phone is there whose line could be shown
const plain = [0, 0, 0.13, -0.43, 0.24, 0.71, 0.38, -0.14, 0.5, 1, 0.63, -0.71, 0.75, 0.43, 0.88, -0.43, 1, 0]

function line(points, x, height, swing, down) {
    const p = points && points.length === 18 ? points : plain
    const list = []
    for (let i = 0; i < 9; ++i)
        list.push([x + p[2 * i + 1] * swing, p[2 * i] * height])
    if (!down)
        list.reverse()
    // the corners are a little worn
    let path = ""
    for (let i = 0; i < 9; ++i) {
        if (i === 0 || i === 8) {
            path += " L" + list[i][0].toFixed(2) + " " + list[i][1].toFixed(2)
            continue
        }
        const a = toward(list[i], list[i - 1], 2)
        const b = toward(list[i], list[i + 1], 2)
        path += " L" + a[0].toFixed(2) + " " + a[1].toFixed(2) + " Q" + list[i][0].toFixed(2) + " " + list[i][1].toFixed(2) + " " + b[0].toFixed(2) + " " + b[1].toFixed(2)
    }
    return path
}

function toward(from, to, distance) {
    const dx = to[0] - from[0], dy = to[1] - from[1], length = Math.hypot(dx, dy)
    const part = length > 0 ? Math.min(distance / length, 0.45) : 0
    return [from[0] + dx * part, from[1] + dy * part]
}

// The half on the left ends at `x`, the one on the right begins there.
function left(points, x, height, swing, radius) {
    const r = Math.min(radius, height / 2)
    return "M" + r + " 0" + line(points, x, height, swing, true) + " L" + r + " " + height + " Q0 " + height + " 0 " + (height - r) + " L0 " + r + " Q0 0 " + r + " 0 Z"
}
function right(points, x, width, height, swing, radius) {
    const r = Math.min(radius, height / 2)
    return "M" + (width - r) + " " + height + line(points, x, height, swing, false) + " L" + (width - r) + " 0 Q" + width + " 0 " + width + " " + r
        + " L" + width + " " + (height - r) + " Q" + width + " " + height + " " + (width - r) + " " + height + " Z"
}
// Only the line itself
function seam(points, x, height, swing) {
    return line(points, x, height, swing, true).replace(" L", "M")
}

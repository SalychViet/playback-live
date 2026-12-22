import AppKit
let a = CommandLine.arguments
let (num, title, out) = (a[1], a[2], a[3])
let W = 720, H = 1600
let rep = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: W, pixelsHigh: H, bitsPerSample: 8, samplesPerPixel: 4, hasAlpha: true, isPlanar: false, colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
NSGraphicsContext.saveGraphicsState()
NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)
NSColor(red: 0.118, green: 0.118, blue: 0.118, alpha: 1).setFill()
NSRect(x: 0, y: 0, width: W, height: H).fill()
let p = NSMutableParagraphStyle(); p.alignment = .center
func draw(_ s: String, _ size: CGFloat, _ color: NSColor, _ y: CGFloat, _ h: CGFloat) {
    let at: [NSAttributedString.Key: Any] = [.font: NSFont.boldSystemFont(ofSize: size), .foregroundColor: color, .paragraphStyle: p]
    (s as NSString).draw(in: NSRect(x: 40, y: y, width: CGFloat(W - 80), height: h), withAttributes: at)
}
draw("PLAYBACK LIVE", 34, NSColor(red: 0.6, green: 0.6, blue: 0.6, alpha: 1), 1080, 60)
draw(num, 64, NSColor(red: 1, green: 0.62, blue: 0.1, alpha: 1), 900, 100)
draw(title, 52, NSColor(red: 0.9, green: 0.9, blue: 0.9, alpha: 1), 480, 400)
NSGraphicsContext.restoreGraphicsState()
try! rep.representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: out))

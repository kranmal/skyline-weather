// Draws an SVG as an opaque 1024 px PNG. App icons may not have an alpha channel.
import AppKit
let a = CommandLine.arguments
let image = NSImage(contentsOfFile: a[1])!
let c = CGContext(data: nil, width: 1024, height: 1024, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
NSGraphicsContext.current = NSGraphicsContext(cgContext: c, flipped: false)
image.draw(in: NSRect(x: 0, y: 0, width: 1024, height: 1024))
try! NSBitmapImageRep(cgImage: c.makeImage()!).representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: a[2]))

import AppKit
import CryptoKit
import ImageIO
import UniformTypeIdentifiers

/// Binary frame header for a clipboard image (see PROTOCOL.md, Clipboard).
nonisolated struct ClipboardImageHeader: Codable, Sendable {
    var type: String
    var mime: String?
    var width: Int?
    var height: Int?
}

/// Image clipboard helpers: PNG encoding within the size limit, hashing and
/// thumbnails. Pure functions, safe to run off the main actor.
nonisolated enum ClipboardImage {
    /// Advertised in `hello.capabilities`; images go only to a phone that lists it.
    static let capability = "clipboard_image"
    static let frameType = "clipboard_image"
    static let mime = "image/png"
    /// Largest PNG sent or accepted (12 MiB, inside the 16 MiB frame limit).
    static let maxBytes = 12 * 1024 * 1024
    static let maxAttempts = 6

    struct Fitted: @unchecked Sendable {
        let png: Data
        let width: Int
        let height: Int
        let thumbnail: CGImage?
    }

    static func sha256(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    static func cgImage(from data: Data) -> CGImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        return CGImageSourceCreateImageAtIndex(source, 0, nil)
    }

    static func isPNG(_ data: Data) -> Bool {
        data.starts(with: [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A])
    }

    /// A small version for the history list.
    static func thumbnail(of data: Data, maxPixels: Int = 160) -> CGImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixels,
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }

    /// The image as a PNG of at most `maxBytes`: `originalPNG` as is when it
    /// already fits, otherwise re-encoded and shrunk (by √(limit/size) with a
    /// 10% margin) until it does. Nil if it still doesn't fit.
    static func fit(_ image: CGImage, originalPNG: Data?) -> Fitted? {
        if let originalPNG, originalPNG.count <= maxBytes {
            return Fitted(png: originalPNG, width: image.width, height: image.height,
                          thumbnail: thumbnail(of: originalPNG))
        }
        var width = image.width
        var height = image.height
        for _ in 0..<maxAttempts {
            guard let png = encodePNG(image, width: width, height: height) else { return nil }
            if png.count <= maxBytes {
                return Fitted(png: png, width: width, height: height, thumbnail: thumbnail(of: png))
            }
            let scale = (Double(maxBytes) / Double(png.count)).squareRoot() * 0.9
            let w = max(1, Int((Double(width) * scale).rounded()))
            let h = max(1, Int((Double(height) * scale).rounded()))
            (width, height) = (w < width || h < height) ? (w, h) : (max(1, width - 1), max(1, height - 1))
        }
        return nil
    }

    static func encodePNG(_ image: CGImage, width: Int, height: Int) -> Data? {
        var source = image
        if width != image.width || height != image.height {
            guard let space = CGColorSpace(name: CGColorSpace.sRGB),
                  let context = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8,
                                          bytesPerRow: 0, space: space,
                                          bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return nil }
            context.interpolationQuality = .high
            context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
            guard let scaled = context.makeImage() else { return nil }
            source = scaled
        }
        let data = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(data, UTType.png.identifier as CFString, 1, nil)
        else { return nil }
        CGImageDestinationAddImage(destination, source, nil)
        guard CGImageDestinationFinalize(destination) else { return nil }
        return data as Data
    }
}

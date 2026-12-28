import MapKit
import SwiftUI

struct RadarScreen: View {
    let model: Model, place: Place
    /// Nil means "the latest", so new frames keep appearing until an earlier time is picked.
    @State private var picked: Int?
    @AppStorage("radarRain") private var rain = true
    @AppStorage("radarQuakes") private var quakes = true

    var body: some View {
        let frames = model.radar?.frames ?? []
        let index = frames.firstIndex { $0.timeMs == picked } ?? frames.count - 1
        let frame = frames[safe: index]
        VStack(spacing: 0) {
            RadarMap(place: place, frame: rain ? frame : nil, quakes: quakes ? (model.quakes?.quakes ?? []).filter { model.now - $0.timeMs < 7 * dayMs } : [])
                .id("\(place.id) \(place.lat) \(place.lon)")
                .ignoresSafeArea(edges: .top)
                .overlay(alignment: .topLeading) {
                    HStack(spacing: 8) { chip("Rain", $rain); chip("Earthquakes", $quakes) }.padding(12)
                }
            panel(frames, index, frame)
        }
    }

    private func chip(_ name: String, _ on: Binding<Bool>) -> some View {
        Button { on.wrappedValue.toggle() } label: {
            Text(name).sized(15, .semibold).foregroundStyle(on.wrappedValue ? .white : Color.ink).padding(.horizontal, 14).frame(minHeight: 44)
                .background(on.wrappedValue ? Color.ink : .white, in: .rect(cornerRadius: 10)).overlay { RoundedRectangle(cornerRadius: 10).stroke(Color.ink, lineWidth: 1) }
        }.buttonStyle(.plain).accessibilityAddTraits(on.wrappedValue ? .isSelected : [])
    }

    private func panel(_ frames: [RadarFrame], _ index: Int, _ frame: RadarFrame?) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            if topWarning(model.warnings, place, model.now) == nil, let line = radarLines.say(model.saved.mood, Calendar.current.ordinality(of: .day, in: .year, for: Date(ms: model.now)) ?? 1) {
                Text("\"\(line)\"").sized(18, .heavy).wraps()
            }
            if let frame {
                let minutes = max((model.now - frame.timeMs) / 60_000, 0)
                let time = phoneClock.string(from: Date(ms: frame.timeMs))
                Text("Rain at \(time), " + (minutes < 60 ? "\(minutes) min ago" : "\(minutes / 60) h \(minutes % 60) min ago")).sized(16, .semibold)
                if model.radarProblem { Text("Can't get newer pictures.").sized(14, .bold) }
                if frames.count > 1 {
                    Slider(value: Binding(get: { Double(index) }, set: { v in
                        let i = min(max(Int(v.rounded()), 0), frames.count - 1)
                        picked = i == frames.count - 1 ? nil : frames[i].timeMs
                    }), in: 0...Double(frames.count - 1), step: 1) { Text("Time") }.accessibilityValue(time)
                }
                Text("Blue is lighter rain, yellow to red is heavier. This shows past rain, not a forecast. Red circles are earthquakes from the last 7 days.").sized(13).foregroundStyle(Color.muted).wraps()
            } else {
                let failed = model.radarProblem || model.radar != nil
                HStack {
                    Text(failed ? "Can't get the rain radar." : "Getting the rain radar").sized(16)
                    Spacer()
                    if failed { Button("Try again") { model.loadRadar(force: true) }.sized(16, .bold).frame(minHeight: 44) }
                }
            }
            Credit(text: "Radar by RainViewer", url: "https://www.rainviewer.com/")
        }.frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 20).padding(.top, 12).background(.white)
    }
}

private let phoneClock = formatter("HH:mm", zone: .current, locale: "en_US_POSIX")

private struct RadarMap: UIViewRepresentable {
    let place: Place, frame: RadarFrame?, quakes: [Quake]

    func makeCoordinator() -> Drawer { Drawer() }

    func makeUIView(context: Context) -> MKMapView {
        let map = MKMapView()
        map.delegate = context.coordinator
        map.overrideUserInterfaceStyle = .light
        map.isRotateEnabled = false
        map.isPitchEnabled = false
        let quiet = MKStandardMapConfiguration(emphasisStyle: .muted)
        quiet.pointOfInterestFilter = .excludingAll
        map.preferredConfiguration = quiet
        map.cameraZoomRange = MKMapView.CameraZoomRange(minCenterCoordinateDistance: 60_000)
        let middle = CLLocationCoordinate2D(latitude: place.lat, longitude: place.lon)
        map.region = MKCoordinateRegion(center: middle, latitudinalMeters: 600_000, longitudinalMeters: 600_000)
        let dot = Spot(quake: nil)
        dot.coordinate = middle
        dot.title = place.label
        map.addAnnotation(dot)
        return map
    }

    func updateUIView(_ map: MKMapView, context: Context) {
        let c = context.coordinator
        if c.shown != frame {
            c.shown = frame
            // Only the picture being looked at is loaded.
            map.removeOverlays(map.overlays)
            if let frame { map.addOverlay(RainTiles(frame.tiles), level: .aboveRoads) }
        }
        let ids = quakes.map(\.id)
        if c.quakes != ids {
            c.quakes = ids
            map.removeAnnotations(map.annotations.filter { ($0 as? Spot)?.quake != nil })
            map.addAnnotations(quakes.map { q in
                let s = Spot(quake: q)
                s.coordinate = CLLocationCoordinate2D(latitude: q.lat, longitude: q.lon)
                s.title = String(format: "Magnitude %.1f", q.mag)
                s.subtitle = q.place
                return s
            })
        }
    }

    final class Spot: MKPointAnnotation {
        let quake: Quake?
        init(quake: Quake?) { self.quake = quake }
    }

    final class Drawer: NSObject, MKMapViewDelegate {
        var shown: RadarFrame?
        var quakes: [String] = []

        func mapView(_ map: MKMapView, rendererFor overlay: MKOverlay) -> MKOverlayRenderer {
            let r = MKTileOverlayRenderer(overlay: overlay)
            r.alpha = 0.75
            return r
        }

        func mapView(_ map: MKMapView, viewFor annotation: MKAnnotation) -> MKAnnotationView? {
            guard let spot = annotation as? Spot else { return nil }
            let v = MKAnnotationView(annotation: spot, reuseIdentifier: nil)
            // Magnitude 1 is 5 points, 5 is 14 and 8 is 30.
            let r: CGFloat = spot.quake.map { q in q.mag <= 5 ? 5 + max(q.mag - 1, 0) * 9 / 4 : 14 + min(q.mag - 5, 3) * 16 / 3 } ?? 8.5
            v.frame = CGRect(x: 0, y: 0, width: r * 2, height: r * 2)
            v.layer.cornerRadius = r
            let red = UIColor(red: 217 / 255, green: 58 / 255, blue: 38 / 255, alpha: 1)
            v.backgroundColor = spot.quake == nil ? UIColor(Color.ink) : red.withAlphaComponent(0.35)
            v.layer.borderColor = spot.quake == nil ? UIColor.white.cgColor : red.cgColor
            v.layer.borderWidth = spot.quake == nil ? 3 : 2
            v.canShowCallout = true
            // Every earthquake is drawn, however close together they are.
            v.displayPriority = .required
            v.collisionMode = .none
            v.zPriority = spot.quake == nil ? .max : .defaultUnselected
            return v
        }
    }
}

/// RainViewer's pictures stop at zoom 7. Closer in, the matching corner of a zoom 7 tile is enlarged.
private final class RainTiles: MKTileOverlay {
    private static let deepest = 7
    init(_ template: String) {
        super.init(urlTemplate: template)
        tileSize = CGSize(width: 512, height: 512)
        canReplaceMapContent = false
        maximumZ = 12
    }

    override func loadTile(at path: MKTileOverlayPath) async throws -> Data {
        let extra = path.z - Self.deepest
        guard extra > 0 else { return try await super.loadTile(at: path) }
        var parent = path
        parent.x >>= extra
        parent.y >>= extra
        parent.z = Self.deepest
        let whole = try await super.loadTile(at: parent)
        guard let image = UIImage(data: whole)?.cgImage else { return whole }
        let n = 1 << extra, side = image.width / n
        guard side > 0, let part = image.cropping(to: CGRect(x: (path.x % n) * side, y: (path.y % n) * side, width: side, height: side)) else { return whole }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: tileSize, format: format).pngData { _ in UIImage(cgImage: part).draw(in: CGRect(origin: .zero, size: tileSize)) }
    }
}

import SwiftUI
import AVFoundation
import Network

@main struct FoldGlueApp: App {
    var body: some Scene { WindowGroup { Root() } }
}

struct Root: View {
    @AppStorage("ip") private var ip = ""
    @AppStorage("code") private var code = ""
    @AppStorage("quality") private var quality = 100.0
    @AppStorage("size") private var size = 390.0
    @AppStorage("buttons") private var buttons = true
    @AppStorage("awake") private var awake = true
    @AppStorage("right") private var right = false
    @State private var link: Link?
    @State private var error = ""
    @State private var settings = false
    @State private var dark = false
    @State private var brightness: CGFloat = 0.5

    private let gradient = LinearGradient(colors: [Color(red: 0.10, green: 0.14, blue: 0.49),
        Color(red: 0.27, green: 0.15, blue: 0.63), Color(red: 0, green: 0.41, blue: 0.36)],
        startPoint: .topLeading, endPoint: .bottomTrailing)

    var body: some View {
        Group {
            if let link { viewer(link).transition(.opacity) } else { home.transition(.opacity) }
        }
        .animation(.easeInOut(duration: 0.3), value: link == nil)
        .preferredColorScheme(.dark)
        .overlay {
            if dark { Color.black.ignoresSafeArea().onLongPressGesture { sleep(false) } }
        }
        .statusBarHidden(dark)
        .persistentSystemOverlays(dark ? .hidden : .automatic)
        .sheet(isPresented: $settings) { options }
    }

    private var home: some View {
        ZStack {
            gradient.ignoresSafeArea()
            VStack(spacing: 18) {
                Image(systemName: "rectangle.split.2x1.fill").font(.system(size: 64))
                Text("FoldGlue").font(.largeTitle.bold())
                Text(tr("Внешний экран раскладушки")).opacity(0.7)
                Text("v" + (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "?")).font(.caption).opacity(0.6)
                Picker(tr("Роль"), selection: $right) {
                    Text(tr("Правый (B)")).tag(true)
                    Text(tr("Внешний (C)")).tag(false)
                }.pickerStyle(.segmented)
                VStack(spacing: 12) {
                    field("wifi", tr("IP телефона A"), $ip, .numbersAndPunctuation)
                    field("key.fill", tr("Код с телефона A"), $code, .numberPad)
                }.padding().glassCard()
                Button(action: connect) { Label(tr("Подключиться"), systemImage: "link").frame(maxWidth: .infinity) }
                    .glassButton(prominent: true).controlSize(.large)
                Button { settings = true } label: { Label(tr("Настройки"), systemImage: "slider.horizontal.3") }.glassButton()
                if !error.isEmpty { Text(error).foregroundStyle(.yellow).multilineTextAlignment(.center) }
                if error.contains(tr("локальной сети")) {
                    Button(tr("Открыть настройки")) { UIApplication.shared.open(URL(string: UIApplication.openSettingsURLString)!) }.glassButton()
                }
            }.padding(28).foregroundStyle(.white)
        }
    }

    private func field(_ icon: String, _ hint: String, _ text: Binding<String>, _ keyboard: UIKeyboardType) -> some View {
        HStack {
            Image(systemName: icon).frame(width: 28)
            TextField(hint, text: text).keyboardType(keyboard)
        }
    }

    private var options: some View {
        NavigationStack {
            Form {
                Section(tr("Картинка (со следующего подключения)")) {
                    Text(tr("Качество") + ": \(Int(quality))%")
                    Slider(value: $quality, in: 50...100, step: 10)
                    Text(tr("Ширина стола") + ": \(Int(size))")
                    Slider(value: $size, in: 320...520, step: 10)
                }
                Section(tr("Управление")) {
                    Toggle(tr("Кнопки внизу"), isOn: $buttons)
                    Toggle(tr("Не гасить экран"), isOn: $awake)
                }
            }
            .navigationTitle(tr("Настройки"))
            .toolbar { Button(tr("Готово")) { settings = false } }
        }
    }

    private func viewer(_ link: Link) -> some View {
        VStack(spacing: 0) {
            Screen(link: link)
            if buttons {
                HStack {
                    key("chevron.left") { link.command(0) }
                    key("house.fill") { link.command(1) }
                    key("arrow.down.to.line") { link.command(6) }
                    key("arrow.up.to.line") { link.command(7) }
                    key("power") { disconnect() }
                }.padding(.vertical, 12).glassCard().padding(8)
            } else {
                Button(tr("Отключиться")) { disconnect() }.font(.caption2).padding(2)
            }
        }
        .background(Color.black)
        .onAppear { UIApplication.shared.isIdleTimerDisabled = awake }
    }

    private func key(_ icon: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { Image(systemName: icon).font(.title2).frame(maxWidth: .infinity) }
    }

    private func connect() {
        guard let pin = Int32(code) else { error = tr("Введи код"); return }
        error = ""
        let new = Link(host: ip.trimmingCharacters(in: .whitespaces), pin: pin, right: right)
        new.failed = { message in sleep(false); error = message; link = nil }
        new.folded = { shut in sleep(!shut) }
        link = new
    }

    /** «Выключенный» экран: чёрный и без подсветки. */
    private func sleep(_ off: Bool) {
        if off == dark { return }
        if off { brightness = UIScreen.main.brightness }
        UIScreen.main.brightness = off ? 0 : brightness
        dark = off
        link?.dark = off
    }

    private func disconnect() {
        sleep(false)
        link?.close()
        link = nil
        UIApplication.shared.isIdleTimerDisabled = false
    }
}

/// Протокол тот же, что у Android-телефона C (порт 7345, режим 4).
final class Link {
    let host: String
    let pin: Int32
    let right: Bool
    var mode = 0
    var failed: (String) -> Void = { _ in }
    var folded: (Bool) -> Void = { _ in }
    var dark = false
    private var fd: Int32 = -1
    private var generation = 0
    private let writer = DispatchQueue(label: "write")

    init(host: String, pin: Int32, right: Bool) { self.host = host; self.pin = pin; self.right = right }

    func close() {
        generation += 1
        if fd >= 0 { shutdown(fd, SHUT_RDWR); Darwin.close(fd); fd = -1 }
    }

    func start(width: Int32, height: Int32, layer: AVSampleBufferDisplayLayer) {
        close()
        let mine = generation
        Thread.detachNewThread { [self] in
            let s = socket(AF_INET, SOCK_STREAM, 0)
            var address = sockaddr_in()
            address.sin_family = sa_family_t(AF_INET)
            address.sin_port = UInt16(7345).bigEndian
            inet_pton(AF_INET, host, &address.sin_addr)
            var on: Int32 = 1
            setsockopt(s, SOL_SOCKET, SO_NOSIGPIPE, &on, 4)
            let ok = withUnsafePointer(to: &address) {
                $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { connect(s, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) }
            }
            func fail(_ message: String) {
                DispatchQueue.main.async { if mine == self.generation { self.close(); self.failed(message) } }
            }
            guard ok == 0 else { Darwin.close(s); diagnose(host) { fail($0) }; return }
            fd = s

            func read(_ count: Int) -> Data? {
                var data = Data(count: count)
                var done = 0
                while done < count {
                    let got = data.withUnsafeMutableBytes { recv(s, $0.baseAddress! + done, count - done, 0) }
                    if got <= 0 { return nil }
                    done += got
                }
                return data
            }
            func int() -> Int? { read(4).map { $0.reduce(0) { $0 << 8 | Int($1) } } }

            send(bytes(0x464F4C44) + bytes(pin))
            guard int() == 0x464F4C44, read(1)?.first == 1 else { fail(tr("A не принял код")); return }
            let across = Int32(UserDefaults.standard.object(forKey: "size") as? Double ?? 390)
            if right { send(bytes(1)) }
            else { send(bytes(4) + bytes(width) + bytes(height) + bytes(width * 160 / across)) }
            guard let layout = int(), let length = int(), let config = read(length) else { fail(tr("A не прислал видео")); return }

            mode = layout
            let sets = units(config)
            var format: CMVideoFormatDescription?
            if sets.count >= 2 {
                let sps = [UInt8](sets[0]), pps = [UInt8](sets[1])
                sps.withUnsafeBufferPointer { a in
                    pps.withUnsafeBufferPointer { b in
                        let pointers = [a.baseAddress!, b.baseAddress!]
                        let sizes = [a.count, b.count]
                        _ = CMVideoFormatDescriptionCreateFromH264ParameterSets(allocator: nil, parameterSetCount: 2,
                            parameterSetPointers: pointers, parameterSetSizes: sizes, nalUnitHeaderLength: 4, formatDescriptionOut: &format)
                    }
                }
            }
            guard let format else { fail(tr("Непонятный формат видео")); return }

            while mine == generation, let raw = int() {
                let size = Int(Int32(truncatingIfNeeded: raw))
                if size < 0 {
                    DispatchQueue.main.async { self.folded(size == -2) }
                    continue
                }
                guard let packet = read(size) else { break }
                var avcc = Data()
                for unit in units(packet) { avcc += bytes(Int32(unit.count)) + unit }
                var block: CMBlockBuffer?
                CMBlockBufferCreateWithMemoryBlock(allocator: nil, memoryBlock: nil, blockLength: avcc.count,
                    blockAllocator: nil, customBlockSource: nil, offsetToData: 0, dataLength: avcc.count,
                    flags: kCMBlockBufferAssureMemoryNowFlag, blockBufferOut: &block)
                guard let block else { continue }
                _ = avcc.withUnsafeBytes {
                    CMBlockBufferReplaceDataBytes(with: $0.baseAddress!, blockBuffer: block, offsetIntoDestination: 0, dataLength: avcc.count)
                }
                var sample: CMSampleBuffer?
                var total = avcc.count
                CMSampleBufferCreateReady(allocator: nil, dataBuffer: block, formatDescription: format, sampleCount: 1,
                    sampleTimingEntryCount: 0, sampleTimingArray: nil, sampleSizeEntryCount: 1, sampleSizeArray: &total,
                    sampleBufferOut: &sample)
                guard let sample else { continue }
                if let list = CMSampleBufferGetSampleAttachmentsArray(sample, createIfNecessary: true) {
                    let first = unsafeBitCast(CFArrayGetValueAtIndex(list, 0), to: CFMutableDictionary.self)
                    CFDictionarySetValue(first, Unmanaged.passUnretained(kCMSampleAttachmentKey_DisplayImmediately).toOpaque(),
                        Unmanaged.passUnretained(kCFBooleanTrue).toOpaque())
                }
                if layer.sampleBufferRenderer.status == .failed { layer.sampleBufferRenderer.flush() }
                layer.sampleBufferRenderer.enqueue(sample)
            }
            fail(tr("Связь потеряна"))
        }
    }

    func send(_ data: Data) {
        let s = fd
        writer.async { if s >= 0 { _ = data.withUnsafeBytes { Darwin.send(s, $0.baseAddress!, data.count, 0) } } }
    }

    func command(_ n: UInt8) { send(Data([1, n])) }
}

func bytes(_ value: Int32) -> Data { withUnsafeBytes(of: value.bigEndian) { Data($0) } }

/// Не подключились: спрашиваем у системы, не запрещён ли доступ к локальной сети.
func diagnose(_ host: String, _ done: @escaping (String) -> Void) {
    let probe = NWConnection(host: NWEndpoint.Host(host), port: 7345, using: .tcp)
    let queue = DispatchQueue(label: "probe")
    var finished = false
    func finish() {
        if finished { return }
        finished = true
        let denied = probe.currentPath?.unsatisfiedReason == .localNetworkDenied
        probe.cancel()
        done(denied ? tr("Нет доступа к локальной сети. Включи его для FoldGlue в настройках.")
                    : tr("Не достучался до ") + host + ". " + tr("Проверь IP и что склейка на A запущена."))
    }
    probe.stateUpdateHandler = { state in
        if case .ready = state { finish() }
    }
    probe.start(queue: queue)
    queue.asyncAfter(deadline: .now() + 3) { finish() }
}

/// Режет поток Annex B на NAL-блоки.
func units(_ data: Data) -> [Data] {
    let b = [UInt8](data)
    var starts: [(Int, Int)] = []
    var i = 0
    while i + 2 < b.count {
        if b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1 {
            starts.append((i > 0 && b[i - 1] == 0 ? i - 1 : i, i + 3))
            i += 3
        } else { i += 1 }
    }
    return starts.indices.map { n in Data(b[starts[n].1 ..< (n + 1 < starts.count ? starts[n + 1].0 : b.count)]) }
}

struct Screen: UIViewRepresentable {
    let link: Link
    func makeUIView(context: Context) -> VideoView { VideoView(link: link) }
    func updateUIView(_ view: VideoView, context: Context) {}
}

final class VideoView: UIView {
    override class var layerClass: AnyClass { AVSampleBufferDisplayLayer.self }
    private let link: Link
    private var sent = CGSize.zero
    private var last = CGSize.zero
    private var fingers: [UITouch] = []
    private var pending: DispatchWorkItem?

    init(link: Link) {
        self.link = link
        super.init(frame: .zero)
        isMultipleTouchEnabled = true
        if link.right { (layer as! AVSampleBufferDisplayLayer).videoGravity = .resize }
    }
    required init?(coder: NSCoder) { fatalError() }

    override func layoutSubviews() {
        super.layoutSubviews()
        guard bounds.size != last, bounds.width > 0 else { return }
        last = bounds.size
        pending?.cancel()
        // первый раз сразу, повороты только когда телефон улёгся
        let work = DispatchWorkItem { [weak self] in self?.restart() }
        pending = work
        DispatchQueue.main.asyncAfter(deadline: .now() + (sent == .zero ? 0 : 1.5), execute: work)
    }

    private func restart() {
        if link.dark { return }
        let quality = (UserDefaults.standard.object(forKey: "quality") as? Double ?? 100) / 100
        let scale = min(UIScreen.main.scale, 1080 / min(bounds.width, bounds.height)) * quality
        sent = CGSize(width: Int(bounds.width * scale) / 16 * 16, height: Int(bounds.height * scale) / 16 * 16)
        link.start(width: Int32(sent.width), height: Int32(sent.height), layer: layer as! AVSampleBufferDisplayLayer)
    }

    private func report(_ action: UInt8, _ index: Int) {
        var data = Data([0, action, UInt8(index), UInt8(fingers.count)])
        for (id, touch) in fingers.enumerated() {
            let p = touch.location(in: self)
            var x = Float(p.x / bounds.width * sent.width), y = Float(p.y / bounds.height * sent.height)
            if link.right { // правая (или нижняя) половина общего стола
                let u = Float(p.x / bounds.width), v = Float(p.y / bounds.height)
                if link.mode == 1 { x = u * 1600; y = 720 + v * 720 } else { x = 720 + u * 720; y = v * 1600 }
            }
            data += bytes(Int32(id)) + bytes(Int32(bitPattern: x.bitPattern)) + bytes(Int32(bitPattern: y.bitPattern))
        }
        link.send(data)
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        for touch in touches where fingers.count < 10 {
            fingers.append(touch)
            report(fingers.count == 1 ? 0 : 5, fingers.count - 1)
        }
    }
    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        if !fingers.isEmpty { report(2, 0) }
    }
    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        for touch in touches {
            guard let index = fingers.firstIndex(of: touch) else { continue }
            report(fingers.count == 1 ? 1 : 6, index)
            fingers.remove(at: index)
        }
    }
    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        if !fingers.isEmpty { report(3, 0) }
        fingers.removeAll()
    }
}

/// Liquid Glass на iOS 26+, на старых обычный материал.
extension View {
    @ViewBuilder func glassCard() -> some View {
        if #available(iOS 26.0, *) {
            glassEffect(.regular, in: RoundedRectangle(cornerRadius: 24))
        } else {
            background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 24))
        }
    }

    @ViewBuilder func glassButton(prominent: Bool = false) -> some View {
        if #available(iOS 26.0, *) {
            if prominent { buttonStyle(.glassProminent) } else { buttonStyle(.glass) }
        } else {
            if prominent { buttonStyle(.borderedProminent) } else { buttonStyle(.bordered) }
        }
    }
}

private let english: [String: String] = ["Мбит/с": "Mbit/s", " СЛОЖИ СЕЙЧАС (": " FOLD NOW (", " из 5)": " of 5)", " из 5): ": " of 5): ", " с (0 = никогда)": " s (0 = never)", "/5, наклон ": "/5, tilt ", "A не принял код (после 5 ошибок ждать 5 минут)": "A rejected the code (after 5 errors wait 5 minutes)", "A не принял код": "A rejected the code", "A не прислал видео": "A sent no video", "Готово: приближение ": "Done: proximity ", "Не вышло: датчики не видят складывание": "Failed: sensors do not see folding", "РАЗЛОЖИ": "UNFOLD", "IP телефона A": "Phone A IP", "IP-телефона-A": "phone-A-IP", "Shizuku не запущен. Открыть его?": "Shizuku is not running. Open it?", "Shizuku не скачан. Открыть страницу загрузки?": "Shizuku is not installed. Open the download page?", "\nShizuku не запущен": "\nShizuku is not running", "\nОшибка: ": "\nError: ", "\nпакетов получено: ": "\npackets received: ", "iPhone как обложка (Safari, та же сеть):\nhttp://": "iPhone as cover screen (Safari, same network):\nhttp://", "Битрейт на половину": "Bitrate per half", "Введи код": "Enter the code", "Видимость": "Opacity", "Внешний экран раскладушки": "Foldable companion screen", "Готово": "Done", "Громкость и яркость как на A": "Volume and brightness follow A", "Дизайн": "Design", "Жду телефон B": "Waiting for phone B", "Закрыть": "Close", "Запускаю сервер…": "Starting server…", "Запустить": "Start", "Искать телефон A": "Find phone A", "Ищу прошлый телефон A…": "Looking for the last phone A…", "Калибр.": "Calib.", "Калибровка: 5 раз. Приготовься": "Calibration: 5 times. Get ready", "Картинка (со следующего подключения)": "Picture (next connection)", "Качество картинки": "Picture quality", "Клавиатура (режим ноутбука)": "Keyboard (laptop mode)", "Кнопки внизу": "Bottom buttons", "Код для B: ": "Code for B: ", "Код с телефона A": "Code from phone A", "Копировать": "Copy", "На телефоне B": "On phone B", "Настройки": "Settings", "Не вышло": "Failed", "Не гасить экран": "Keep screen on", "Не достучался до ": "Cannot reach ", "Не запустилось": "Failed to start", "Непонятный формат видео": "Unknown video format", "Нет доступа к локальной сети. Включи его для FoldGlue в настройках.": "No local network access. Enable it for FoldGlue in Settings.", "Нечем открыть": "No app to open it", "Отключиться": "Disconnect", "Открыть настройки": "Open Settings", "Открыть": "Open", "Отмена": "Cancel", "Панель кнопок (на этом телефоне)": "Button panel (this phone)", "Передавать звук на B": "Send sound to B", "Переподключаюсь": "Reconnecting", "Плотность (меньше = мельче)": "Density (lower = smaller)", "Подключаюсь к ": "Connecting to ", "Подключиться": "Connect", "Показать без B": "Show without B", "Приготовься складывать (": "Get ready to fold (", "Прятать через": "Hide after", "Разложи и подожди": "Unfold and wait", "Разреши доступ и нажми ещё раз": "Allow access and tap again", "Режим ноутбука (A горизонтально)": "Laptop mode (A landscape)", "Сбросить всё": "Reset all", "Связь есть, жду настройки видео": "Connected, waiting for video", "Связь потеряна": "Connection lost", "Сервер завершился, код ": "Server exited, code ", "Сервер не ответил за 10 секунд.\n": "Server did not answer in 10 seconds.\n", "Складывание по датчикам (на A и B)": "Detect folding by sensors (A and B)", "Стучусь к A…": "Knocking on A…", "Сюда": "Here", "Тачпад: повторяет экран A": "Touchpad: mirrors screen A", "Твой девайс нашелся но еще не передал кадр!": "Your device was found but has not sent a frame yet!", "Телефон A (левый)": "Phone A (left)", "Телефон A не найден. Он запущен и в той же сети?": "Phone A not found. Is it running on the same network?", "Телефон A": "Phone A", "Телефон B (правый)": "Phone B (right)", "Телефон B": "Phone B", "Телефон C (внешний экран)": "Phone C (external screen)", "Тест (один телефон)": "Test (one phone)", "Туда": "Back there", "Тёмная тема": "Dark theme", "Управление": "Controls", "Экран (на телефоне A, со следующего запуска)": "Screen (phone A, next start)", "декодер: ": "decoder: ", "локальной сети": "local network", "чужой сервер": "foreign server", "Пробел": "Space", "Стереть": "Delete", "Ввод": "Enter", "СЛОЖИ СЕЙЧАС": "FOLD NOW", "Качество": "Quality", "Ширина стола": "Desk width", "Проверь IP и что склейка на A запущена.": "Check the IP and that A is running.", "Роль": "Role", "Правый (B)": "Right half (B)", "Внешний (C)": "External (C)"]

/// Русский для русской системы, иначе английский.
func tr(_ s: String) -> String {
    Locale.preferredLanguages.first?.hasPrefix("ru") == true ? s : english[s] ?? s
}

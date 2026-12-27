import SwiftUI

struct WeatherInfoIOS {
    let temperature: Double
    let code: Int
    var icon: String {
        switch code {
        case 0: return "☀️"
        case 1, 2: return "⛅️"
        case 3: return "☁️"
        case 45, 48: return "🌫️"
        case 51...57, 61...67, 80...82: return "🌧️"
        case 71...77, 85, 86: return "🌨️"
        case 95...99: return "⛈️"
        default: return "🌤️"
        }
    }
}

final class WeatherIOSStore: ObservableObject {
    @Published var info: WeatherInfoIOS?
    private var loading = false
    func load(force: Bool = false) {
        if loading { return }
        if !force, info != nil { return }
        loading = true
        let url = URL(string: "https://api.open-meteo.com/v1/forecast?latitude=26.150&longitude=119.133&current=temperature_2m,weather_code&timezone=Asia%2FShanghai")!
        URLSession.shared.dataTask(with: url) { data, _, _ in
            var fetched: WeatherInfoIOS?
            if let data = data,
               let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let current = obj["current"] as? [String: Any],
               let rawTemp = current["temperature_2m"] as? Double,
               let code = current["weather_code"] as? Int,
               rawTemp >= -50, rawTemp <= 60 {
                let temp = abs(rawTemp) < 0.05 ? 0.0 : rawTemp
                fetched = WeatherInfoIOS(temperature: temp, code: code)
            }
            DispatchQueue.main.async {
                if let fetched = fetched { self.info = fetched }
                self.loading = false
            }
        }.resume()
    }
    func refresh() { load(force: true) }
}

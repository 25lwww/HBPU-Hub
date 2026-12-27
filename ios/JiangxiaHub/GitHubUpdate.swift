import Foundation

struct GitHubReleaseInfo {
    let version: String
    let notes: String
    let ipaUrl: String
    let ipaName: String
    let pageUrl: String
}

struct GitHubUpdatePrompt: Identifiable {
    let id = UUID()
    let info: GitHubReleaseInfo
}

/// 从 GitHub 仓库的 latest Release 检查更新（iOS 取 .ipa 资源）。
/// 优先走 gh-proxy 加速接口（支持 REST API 代理），失败才回退官方 api.github.com；
/// 下载链接按版本号统一改写成 v6.gh-proxy.org 加速直链。
enum GitHubUpdate {
    private static let apiProxy = "https://gh-proxy.com/https://api.github.com/repos/25lwww/jiangxia-hub/releases/latest"
    private static let apiOfficial = "https://api.github.com/repos/25lwww/jiangxia-hub/releases/latest"
    private static let downloadProxyPrefix = "https://v6.gh-proxy.org/https://github.com/25lwww/jiangxia-hub/releases/download"
    private static let pageProxy = "https://gh-proxy.com/#https://github.com/25lwww/jiangxia-hub/releases/latest"

    static func fetch(completion: @escaping (GitHubReleaseInfo?) -> Void) {
        fetch(from: apiProxy) { info in
            if let info = info {
                completion(info)
            } else {
                fetch(from: apiOfficial, completion: completion)
            }
        }
    }

    private static func fetch(from urlString: String, completion: @escaping (GitHubReleaseInfo?) -> Void) {
        guard let url = URL(string: urlString) else { completion(nil); return }
        var req = URLRequest(url: url)
        req.timeoutInterval = 12
        req.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        req.setValue("JiangxiaHub/\(AppMeta.version)", forHTTPHeaderField: "User-Agent")
        URLSession.shared.dataTask(with: req) { data, _, _ in
            guard let data = data, let j = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let tagRaw = j["tag_name"] as? String else {
                DispatchQueue.main.async { completion(nil) }
                return
            }
            let trimmed = tagRaw.trimmingCharacters(in: .whitespaces)
            var version = trimmed
            if version.hasPrefix("v") || version.hasPrefix("V") { version.removeFirst() }
            guard !version.isEmpty else {
                DispatchQueue.main.async { completion(nil) }
                return
            }
            let downloadTag = (trimmed.hasPrefix("v") || trimmed.hasPrefix("V")) ? trimmed : "v\(version)"
            var ipaUrl = ""
            var ipaName = ""
            if let assets = j["assets"] as? [[String: Any]] {
                for a in assets {
                    guard let n = a["name"] as? String, n.lowercased().hasSuffix(".ipa") else { continue }
                    ipaName = n
                    ipaUrl = "\(downloadProxyPrefix)/\(downloadTag)/\(n)"
                    break
                }
            }
            let info = GitHubReleaseInfo(version: version, notes: (j["body"] as? String) ?? "",
                                         ipaUrl: ipaUrl, ipaName: ipaName,
                                         pageUrl: pageProxy)
            DispatchQueue.main.async { completion(info) }
        }.resume()
    }

    static func isNewer(_ remote: String, _ local: String) -> Bool {
        func parts(_ s: String) -> [Int] {
            var t = s.trimmingCharacters(in: .whitespaces)
            if t.hasPrefix("v") || t.hasPrefix("V") { t.removeFirst() }
            // 0.7.21 是一次特殊版本号，语义上排在 0.7.2 之后、0.7.3 之前；按 0.7.2.1 比较，
            // 否则后续 0.7.3 会被误判成比 0.7.21 旧。
            if t == "0.7.21" { return [0, 7, 2, 1] }
            return t.split(separator: ".").map { Int($0) ?? 0 }
        }
        let a = parts(remote), b = parts(local)
        for i in 0..<max(a.count, b.count) {
            let x = i < a.count ? a[i] : 0
            let y = i < b.count ? b[i] : 0
            if x != y { return x > y }
        }
        return false
    }
}

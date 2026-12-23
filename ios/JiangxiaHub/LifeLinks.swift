import Foundation
import UIKit

enum LifeLinks {
    static let QQ_CHANNEL = "https://pd.qq.com/s/1tv5z2s8q6?b=9"
    static let JDY = "https://syyevby6wd.jiandaoyun.com/dash/63ada59be131a9000a3ed2d6"
    static let SCHOOL = "https://www.hbpu.edu.cn"

    static let LEX_WECHAT_APPID = "wxc83b34a65e93b730"
    static let LEX_WECHAT_SHORT = "#小程序://乐校通/ez4gxHp47B3Hixh"
    static let LEX_WECHAT_SCHEME = "weixin://dl/business/?appid=wxc83b34a65e93b730&path=pages/home/index&query="
    static let LEX_ALIPAY = "alipays://platformapi/startapp?appId=2021002121631750&page=pages%2Fhome%2Findex"
    static let LEX_ALIPAY_FALLBACK = "https://render.alipay.com/p/s/i/?scheme=alipays%3A%2F%2Fplatformapi%2Fstartapp%3FappId%3D2021002121631750%26page%3Dpages%252Fhome%252Findex"

    @discardableResult
    static func openUri(_ string: String) -> Bool {
        guard let url = URL(string: string), UIApplication.shared.canOpenURL(url) else { return false }
        UIApplication.shared.open(url, options: [:], completionHandler: nil)
        return true
    }

    static func openQqChannel() -> String? {
        openUri(QQ_CHANNEL) ? nil : "无法打开 QQ 频道链接"
    }

    static func openLexiaotongAlipay() -> String? {
        if openUri(LEX_ALIPAY) { return nil }
        if openUri(LEX_ALIPAY_FALLBACK) { return nil }
        return "未检测到支付宝，请先安装支付宝客户端"
    }

    static func openLexiaotongWechat() -> String {
        if openUri(LEX_WECHAT_SCHEME) { return "" }
        UIPasteboard.general.string = LEX_WECHAT_SHORT
        if openWechatApp() {
            return "未能直接拉起小程序，已复制短链并打开微信，请粘贴到聊天里点击打开"
        }
        return "未安装微信；小程序链接已复制"
    }

    static func openWechatApp() -> Bool {
        guard let url = URL(string: "weixin://") else { return false }
        if UIApplication.shared.canOpenURL(url) {
            UIApplication.shared.open(url, options: [:], completionHandler: nil)
            return true
        }
        return false
    }

    /// 微信不允许外部 App 直接开内置浏览器：复制链接 + 打开微信，提示粘贴到聊天里点。
    static func openInWechatWeb(_ url: String) -> String {
        UIPasteboard.general.string = url
        if openWechatApp() {
            return "链接已复制并打开微信，请粘贴到聊天里点击，会在微信内置浏览器打开"
        }
        if openUri(url) { return "未安装微信，已用浏览器打开" }
        return "未安装微信，且无法打开链接"
    }

    static func jumpLexiaotong() -> String? {
        let channel = LexiaotongPrefs.channel
        let msg: String?
        if channel == "alipay" { msg = openLexiaotongAlipay() } else { msg = openLexiaotongWechat() }
        if LexiaotongPrefs.hintEnabled {
            return "正在跳转乐校通（\(channel == "alipay" ? "支付宝小程序" : "微信小程序")）· 长按可更换跳转方式"
        }
        return msg
    }
}

enum LexiaotongPrefs {
    private static let channelKey = "lex_channel"
    private static let hintKey = "lex_tip"

    static var channel: String {
        get { UserDefaults.standard.string(forKey: channelKey) ?? "wechat" }
        set { UserDefaults.standard.set(newValue, forKey: channelKey) }
    }

    static var hintEnabled: Bool {
        get {
            if UserDefaults.standard.object(forKey: hintKey) == nil { return true }
            return UserDefaults.standard.bool(forKey: hintKey)
        }
        set { UserDefaults.standard.set(newValue, forKey: hintKey) }
    }

    static func save(channel: String, hint: Bool) {
        self.channel = channel
        self.hintEnabled = hint
    }
}

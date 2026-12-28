import Foundation
import UIKit

enum LifeLinks {
    static let QQ_CHANNEL = "https://pd.qq.com/s/1tv5z2s8q6?b=9"
    static let JDY = "https://syyevby6wd.jiandaoyun.com/dash/63ada59be131a9000a3ed2d6"
    static let DEKT = "https://dektcjd.fjjxu.edu.cn/student/"
    static let PAYMENT = "https://cloud.life.ccb.com/life/mb/index.html#/H5/cloudBillSearch?wParam=zeF%2F5iy93nWnB5fnn2XgieGqmidvio7MCvdGw8WljFOe82eVKG%2F3lphaaRA0hoX2eKQexycpHwRmZeYPeAg4LYREVS%2F8Ba0rtCFBbSntDIuv9TBDBsbAavBCHvsYdSpIM6lFu7QPMUhoqANs6%2FfV8UYOiOS3dNCO2gqzG9CVdWcgsBRRZeFvSqIujkXH24Zon1IjyK5bT3zCc6VwN4L%2FNzU43LBDm2ZR8wkHBp%2Bsj7%2B9D7PSc61crBm1EESR98%2F1PXX6e7n9vz3q2Tb0E0t7Nl9AzBSaO2s1hwZtVOT0GHYi3vut%2BrIY2S38us6Gu%2FCRuC9eMQu%2Bpl2tcgwSJqkH2VXwvfpVH7QE9MdsHIWMABVb%2FZaooQQmvw%3D%3D&encryptParams=2A2C0403FA83488EEC8070DA9EB6AD84EAFC54234E5519016B9BC07CA958F2A569CBB8C9504E4A25F9FDCB877E862960D5A24C2D9996F3EECA15ACF915B3441F71AF1416835C986710F9E80F9B95A7B1750089D71F465F6C774840165FF3B66EB09054B2AC3D7BEFAE9E4B9534DC496B4D284F779C6E14F537AF3AD260FAC2049268910A0D562738E42D160EF33C85BED48243A13F59C550C3F45458EE46E4643B04027060CCA07B4ABB4ADFF81A53880D814E9D080E5B67344309E8A369E16AE975047B6C2B4A73BB8503CDC3126BFD&lcsParam=&channelCode=QR&"
    static let SCHOOL = "https://www.hbpu.edu.cn"
    static let ZHIZI = "https://www.ezlook.top/hall"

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

    private static let tokenKey = "lex_token"
    private static let phoneKey = "lex_phone"
    private static let schoolKey = "lex_school_id"
    private static let investorKey = "lex_investor_id"
    private static let walletPrefKey = "lex_wallet_key"

    static var accountToken: String { UserDefaults.standard.string(forKey: tokenKey) ?? "" }
    static var accountPhone: String { UserDefaults.standard.string(forKey: phoneKey) ?? "" }
    static var schoolId: String { UserDefaults.standard.string(forKey: schoolKey) ?? "" }
    static var investorId: String { UserDefaults.standard.string(forKey: investorKey) ?? "" }
    static var walletKey: String { UserDefaults.standard.string(forKey: walletPrefKey) ?? "" }

    static func saveAccount(token: String, phone: String, schoolId: String, investorId: String, walletKey: String) {
        let d = UserDefaults.standard
        d.set(token, forKey: tokenKey); d.set(phone, forKey: phoneKey)
        d.set(schoolId, forKey: schoolKey); d.set(investorId, forKey: investorKey); d.set(walletKey, forKey: walletKey)
    }

    static func save(channel: String, hint: Bool) {
        self.channel = channel
        self.hintEnabled = hint
    }
}

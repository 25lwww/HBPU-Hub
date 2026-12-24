import Foundation

enum JwxtImport {
    private static let recordSep = "\u{1E}"
    private static let fieldSep = "\u{1F}"

    static func parse(_ raw: String, defaultWeeks: String = "1-21") -> [Lesson] {
        if raw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return [] }
        var result: [Lesson] = []
        var seen = Set<String>()
        for record in raw.components(separatedBy: recordSep) {
            if record.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { continue }
            let f = record.components(separatedBy: fieldSep)
            if f.count < 7 { continue }
            guard let day = Int(f[0].trimmed), (1...7).contains(day) else { continue }
            guard let firstRaw = Int(f[1].trimmed) else { continue }
            let first = min(max(firstRaw, 1), 13)
            let lastRaw = Int(f[2].trimmed) ?? first
            let last = min(max(lastRaw, first), 13)
            let name = String(f[3].trimmed.prefix(80))
            if name.isEmpty { continue }
            let (weeks, parity) = parseWeeks(f[4], defaultWeeks: defaultWeeks)
            let room = String(f[5].trimmed.prefix(60))
            let teacher = String(f[6].trimmed.prefix(40))
            let lesson = Lesson(name: name, room: room, teacher: teacher, weeks: weeks,
                                first: first, last: last, day: day, color: stableColor(name), parity: parity)
            let key = [lesson.name, String(lesson.day), String(lesson.first), String(lesson.last),
                       lesson.weeks, lesson.room, lesson.teacher, String(lesson.parity)].joined(separator: "|")
            if seen.insert(key).inserted { result.append(lesson) }
        }
        return result
    }

    /// 处理 "2-5周,9-19周"、"(1-2节)2-5周,9-19周"、"1-16周(双)" 等写法，
    /// 以及同一门课混用单双周和普通周次，如 "2-4周(双),8-10周(双),17-18周"。
    /// 后一种不能整门课套一个 parity，否则 17 这种奇数周会被丢掉。
    static func parseWeeks(_ raw: String, defaultWeeks: String) -> (weeks: String, parity: Int) {
        var text = raw.replacingOccurrences(of: "（", with: "(")
            .replacingOccurrences(of: "）", with: ")")
            .replacingOccurrences(of: "第", with: "")
        text = replaceRegex("\\([^)]*节[^)]*\\)", in: text, with: " ")
        // 每一段（逗号分隔）单独记录自己的单双周，避免整门课共用一个 parity
        var segments: [(ranges: [(Int, Int)], parity: Int)] = []
        for seg in text.components(separatedBy: CharacterSet(charactersIn: ",，、;；")) {
            let s = seg.trimmingCharacters(in: .whitespaces)
            if s.isEmpty { continue }
            let parity = s.contains("单") ? 1 : (s.contains("双") ? 2 : 0)
            var ranges: [(Int, Int)] = []
            for m in matches("(\\d+)(?:\\s*[-~—至到]\\s*(\\d+))?", in: s) {
                guard m.count >= 2, let a = Int(m[1]), (1...53).contains(a) else { continue }
                let end = Int(m[2]) ?? a
                let b = end < a ? a : min(end, 53)
                if !ranges.contains(where: { $0.0 == a && $0.1 == b }) { ranges.append((a, b)) }
            }
            if !ranges.isEmpty { segments.append((ranges, parity)) }
        }
        if segments.isEmpty { return (defaultWeeks, 0) }
        let parities = Set(segments.map { $0.parity })
        // 所有分段都是同一种单/双周时保留紧凑写法，如 1-16周(双) → weeks=1-16, parity=2
        if parities.count == 1, let p = parities.first, p != 0 {
            var tokens: [String] = []
            var seen = Set<String>()
            for seg in segments {
                for (a, b) in seg.ranges {
                    let token = a == b ? "\(a)" : "\(a)-\(b)"
                    if seen.insert(token).inserted { tokens.append(token) }
                }
            }
            return (tokens.joined(separator: ","), p)
        }
        // 混用写法：带单/双周的分段展开为具体周次，普通分段保留区间
        var tokens: [String] = []
        var seen = Set<String>()
        for seg in segments {
            for (a, b) in seg.ranges {
                if seg.parity == 0 {
                    let token = a == b ? "\(a)" : "\(a)-\(b)"
                    if seen.insert(token).inserted { tokens.append(token) }
                } else {
                    for w in a...b where w % 2 == seg.parity % 2 {
                        let token = "\(w)"
                        if seen.insert(token).inserted { tokens.append(token) }
                    }
                }
            }
        }
        return (tokens.isEmpty ? defaultWeeks : tokens.joined(separator: ","), 0)
    }

    static func normalizeTermTitle(_ raw: String) -> String {
        let t = replaceRegex("\\s+", in: raw, with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
        if let m = matches("(\\d{4}-\\d{4})\\s*学年第?([12])\\s*学期", in: t).first, m.count >= 3 {
            return "\(m[1]) 第\(m[2])学期"
        }
        return ""
    }

    static let termJS = "(function(){var e=document.querySelector('.timetable_title h6.pull-left')||document.querySelector('.timetable_title h6')||document.querySelector('#kbgrid_table_0 h6');return e?e.textContent.trim():'';})()"

    static let gridJS: String = #"""
(function(){
  function clean(s){return (s||'').replace(/\u00a0/g,' ').replace(/\s+/g,' ').trim();}
  function emit(day,first,last,title,weeks,room,teacher){
    return [day,first,last,title,weeks,room,teacher].map(function(v){
      return String(v==null?'':v).replace(/[\u001e\u001f]/g,' ').trim();
    }).join('\u001F');
  }
  function periodsOf(con){
    var periodsText='',room='',teacher='';
    Array.prototype.forEach.call(con.querySelectorAll('p'),function(p){
      var tip=p.querySelector('span[title]');
      var key=tip?clean(tip.getAttribute('title')):'';
      var val=clean(p.textContent);
      if(key.indexOf('节/周')>=0)periodsText=val;
      else if(key.indexOf('上课地点')>=0)room=val;
      else if(key.indexOf('教师')>=0)teacher=val;
    });
    return {periodsText:periodsText,room:room,teacher:teacher};
  }
  var out=[];
  var grid=document.getElementById('kbgrid_table_0')||document.querySelector('table.timetable1');
  if(grid){
    var cells=grid.querySelectorAll('td.td_wrap');
    Array.prototype.forEach.call(cells,function(td){
      var id=(td.id||'').trim();
      var m=id.match(/^(\d+)-(\d+)\b/);
      if(!m)return;
      var day=parseInt(m[1],10);
      var start=parseInt(m[2],10);
      if(!day||!start)return;
      var rs=td.rowSpan||1;
      Array.prototype.forEach.call(td.querySelectorAll('.timetable_con'),function(con){
        var tEl=con.querySelector('.title');
        var title=clean(tEl?tEl.textContent:'');
        if(!title)return;
        var d=periodsOf(con);
        var all=clean(con.textContent);
        function field(label){
          var re=new RegExp(label+'\\s*[:：]\\s*(.*?)(?=\\s*(?:上课地点|教师|教学班|教学班组成|考核方式|选课备注|课程学时组成|周学时|总学时|学分)\\s*[:：]|$)');
          var m=all.match(re);
          return m?m[1].trim():'';
        }
        var pm=d.periodsText.match(/(\d+)\s*[-~—至到]\s*(\d+)\s*节/);
        var p1=pm?parseInt(pm[1],10):start;
        var p2=pm?parseInt(pm[2],10):(start+rs-1);
        var weeksText=d.periodsText.replace(/\([^)]*节[^)]*\)/g,' ').replace(/（[^）]*节[^）]*）/g,' ').trim();
        if(!weeksText)weeksText=field('周数');
        var room=d.room||field('上课地点');
        var teacher=d.teacher||field('教师');
        out.push(emit(day,p1,p2,title,weeksText,room,teacher));
      });
    });
  }
  var list=document.getElementById('kblist_table');
  if(list){
    Array.prototype.forEach.call(list.querySelectorAll('tbody[id^="xq_"]'),function(tb){
      var day=parseInt((tb.id||'').replace('xq_',''),10)||0;
      if(!day)return;
      var curFest='';
      Array.prototype.forEach.call(tb.querySelectorAll('tr'),function(tr){
        var fest=tr.querySelector('span.festival');
        if(fest)curFest=clean(fest.textContent);
        var con=tr.querySelector('.timetable_con');
        if(!con||!curFest)return;
        var tEl=con.querySelector('.title');
        var title=clean(tEl?tEl.textContent:'');
        if(!title)return;
        var ft=curFest;
        var fm=ft.match(/(\d+)\s*[-~—至到]\s*(\d+)/);
        var p1=fm?parseInt(fm[1],10):(parseInt(ft.replace(/\D/g,''),10)||1);
        var p2=fm?parseInt(fm[2],10):p1;
        var all=clean(con.textContent);
        function field(label){
          var re=new RegExp(label+'\\s*[:：]\\s*(.*?)(?=\\s*(?:上课地点|教师|教学班|教学班组成|考核方式|选课备注|课程学时组成|周学时|总学时|学分)\\s*[:：]|$)');
          var m=all.match(re);
          return m?m[1].trim():'';
        }
        out.push(emit(day,p1,p2,title,field('周数'),field('上课地点'),field('教师')));
      });
    });
  }
  return out.join('\u001E');
})()
"""#

    /// 账号密码注入统一身份认证登录页（只填不提交）
    static func fillJS(account: String, password: String) -> String {
        """
        (function(acc,pwd){
          function set(el,v){if(!el)return false;var d=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value');if(d&&d.set){d.set.call(el,v);}else{el.value=v;}el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));return true;}
          var inputs=Array.prototype.slice.call(document.querySelectorAll('input'));
          function visible(i){var t=(i.type||'text').toLowerCase();return t!=='hidden'&&t!=='submit'&&t!=='checkbox'&&t!=='radio'&&t!=='button'&&i.offsetParent!==null;}
          var pass=inputs.filter(function(i){return (i.type||'').toLowerCase()==='password'&&visible(i);})[0];
          var user=inputs.filter(function(i){return visible(i)&&i!==pass&&((i.type||'text').toLowerCase()==='text'||(i.type||'').toLowerCase()==='email'||(i.type||'').toLowerCase()==='tel');})[0];
          var a=set(user,acc),b=set(pass,pwd);
          return (a?'1':'0')+(b?'1':'0');
        })(\(quote(account)),\(quote(password)));
        """
    }

    static func quote(_ s: String) -> String {
        if let data = try? JSONSerialization.data(withJSONObject: [s], options: []),
           let text = String(data: data, encoding: .utf8), text.count >= 2 {
            return String(text.dropFirst().dropLast())
        }
        return "\"\""
    }

    // MARK: - 正则辅助

    private static func replaceRegex(_ pattern: String, in text: String, with replacement: String) -> String {
        guard let re = try? NSRegularExpression(pattern: pattern) else { return text }
        let range = NSRange(text.startIndex..., in: text)
        return re.stringByReplacingMatches(in: text, options: [], range: range, withTemplate: replacement)
    }

    private static func matches(_ pattern: String, in text: String) -> [[String]] {
        guard let re = try? NSRegularExpression(pattern: pattern) else { return [] }
        let ns = text as NSString
        let found = re.matches(in: text, options: [], range: NSRange(location: 0, length: ns.length))
        return found.map { m in
            (0..<m.numberOfRanges).map { i in
                let r = m.range(at: i)
                return r.location == NSNotFound ? "" : ns.substring(with: r)
            }
        }
    }
}

extension String {
    var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}

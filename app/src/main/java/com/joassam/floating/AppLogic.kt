package com.joassam.floating

/** 화면(안드로이드)과 상관없는 순수 계산 — 컴퓨터에서 바로 시험할 수 있게 따로 둠 */
object AppLogic {

    /** 주문관리 화면 안에서 열 주소인지 (같은 사이트면 앱 안, 다른 사이트는 휴대폰 브라우저) */
    fun isInternal(url: String, base: String): Boolean {
        val h = hostOf(url) ?: return false
        val b = hostOf(base) ?: return false
        return h.equals(b, ignoreCase = true)
    }

    fun hostOf(url: String): String? {
        val m = Regex("^https?://([^/?#:]+)", RegexOption.IGNORE_CASE).find(url.trim()) ?: return null
        return m.groupValues[1]
    }

    /** 파일 이름에서 저장할 수 없는 글자 빼기 (한글·공백·괄호는 그대로) */
    fun safeFileName(name: String?): String {
        var s = (name ?: "").replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trim().trim('.')
        if (s.isEmpty()) s = "download"
        if (s.length > 120) {
            val dot = s.lastIndexOf('.')
            val ext = if (dot > 0 && s.length - dot <= 8) s.substring(dot) else ""
            s = s.substring(0, 120 - ext.length) + ext
        }
        return s
    }

    fun mimeFor(name: String, given: String?): String {
        val n = name.lowercase()
        return when {
            n.endsWith(".xls") -> "application/vnd.ms-excel"
            n.endsWith(".xlsx") -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            n.endsWith(".csv") -> "text/csv"
            n.endsWith(".json") -> "application/json"
            n.endsWith(".pdf") -> "application/pdf"
            n.endsWith(".png") -> "image/png"
            n.endsWith(".jpg") || n.endsWith(".jpeg") -> "image/jpeg"
            n.endsWith(".txt") -> "text/plain"
            !given.isNullOrBlank() -> given
            else -> "application/octet-stream"
        }
    }

    /** 자바스크립트 문자열로 안전하게 감싸기 */
    fun js(s: String?): String {
        val x = s ?: ""
        val sb = StringBuilder("\"")
        for (ch in x) {
            when {
                ch == '"' -> sb.append("\\\"")
                ch == '\\' -> sb.append("\\\\")
                ch == '\n' -> sb.append("\\n")
                ch == '\r' -> sb.append("\\r")
                ch == '\t' -> sb.append("\\t")
                ch == ' ' -> sb.append("\\u2028")
                ch == ' ' -> sb.append("\\u2029")
                ch == '<' -> sb.append("\\u003c")
                ch.code < 0x20 -> sb.append(String.format("\\u%04x", ch.code))
                else -> sb.append(ch)
            }
        }
        return sb.append("\"").toString()
    }

    /** 플로팅에서 읽은 주문 문자를 화면에 넘기는 코드 (화면이 받으면 true) */
    fun sharedJs(text: String, sender: String, phone: String, ocr: Boolean, titles: String = ""): String =
        "(function(){try{return !!(window.__joassamShared&&window.__joassamShared({text:" + js(text) +
            ",sender:" + js(sender) + ",senderPhone:" + js(phone) + ",fromOcr:" + (if (ocr) "true" else "false") +
            ",titles:" + js(titles) +
            "}));}catch(e){return false;}})()"

    /** 화면이 아직 받을 준비가 안 됐을 때 쓰는 예전 방식 주소 (?from=float&text=…) */
    fun floatUrl(base: String, text: String, sender: String, ocr: Boolean, phone: String, titles: String = ""): String =
        base.trimEnd('/') + "/?from=float" +
            (if (titles.isNotBlank()) "&titles=" + enc(titles) else "") +
            (if (phone.isNotBlank()) "&senderPhone=" + enc(phone) else "") +
            (if (ocr) "&src=ocr" else "") +
            "&text=" + enc(text) +
            (if (sender.isNotBlank()) "&sender=" + enc(sender) else "")

    fun enc(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xff
            val ch = c.toChar()
            if ((ch in 'a'..'z') || (ch in 'A'..'Z') || (ch in '0'..'9') || ch == '-' || ch == '_' || ch == '.' || ch == '~') sb.append(ch)
            else sb.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
        return sb.toString()
    }

    /** 안드로이드 음성 인식 오류 번호 → 크롬과 같은 이름 (화면 코드가 그대로 알아듣게) */
    fun speechError(code: Int): String = when (code) {
        1, 2, 4, 11 -> "network"           // 네트워크 시간초과·네트워크·서버·서버 끊김
        3 -> "audio-capture"                // 마이크
        5, 8 -> "aborted"                   // 클라이언트·인식기 사용 중
        6, 7 -> "no-speech"                 // 말소리 없음·못 알아들음
        9 -> "not-allowed"                  // 마이크 권한 없음
        10 -> "network"                     // 요청 너무 많음
        12, 13 -> "language-not-supported"
        else -> "aborted"
    }

    /** 이어 듣기(continuous)일 때 다시 들어도 되는 오류인지 */
    fun speechRetryable(code: Int): Boolean = code == 6 || code == 7

    /** 음성 인식 결과 → 화면에 넘길 JSON {alts:[{t,c}]} */
    fun altsJson(texts: List<String>, conf: FloatArray?, max: Int): String {
        val sb = StringBuilder("{\"alts\":[")
        val n = minOf(texts.size, maxOf(1, max))
        for (i in 0 until n) {
            if (i > 0) sb.append(',')
            val c = if (conf != null && i < conf.size && conf[i] >= 0f) conf[i] else if (i == 0) 0.9f else 0.5f
            sb.append("{\"t\":").append(js(texts[i])).append(",\"c\":").append(String.format(java.util.Locale.US, "%.3f", c)).append('}')
        }
        return sb.append("]}").toString()
    }

    fun speechJs(id: Int, kind: String, json: String?): String =
        "window.__joassamSpeech&&window.__joassamSpeech(" + id + "," + js(kind) + "," + (json ?: "null") + ")"

    /** 앱에서 열 탭 이름 (영문 소문자만 허용) */
    fun tabJs(tab: String): String? {
        if (!Regex("^[a-z]{2,20}$").matches(tab)) return null
        return "window.__joassamOpenTab&&window.__joassamOpenTab(" + js(tab) + ")"
    }

    /** v3.2: 사진 글자 인식 결과 한 줄 (위치 포함) */
    data class OcrLine(val top: Int, val bottom: Int, val left: Int, val text: String)

    /** v3.2: 인식된 줄을 사람이 읽는 순서로 — 위에서 아래로, 같은 높이(같은 줄)면 왼쪽에서 오른쪽으로 이어 붙임 (명함처럼 칸이 나뉜 글도) */
    fun joinOcrLines(lines: List<OcrLine>): String {
        val sorted = lines.filter { it.text.isNotBlank() }.sortedWith(compareBy<OcrLine>({ it.top }, { it.left }))
        val rows = ArrayList<MutableList<OcrLine>>()
        for (l in sorted) {
            val row = rows.lastOrNull()
            if (row != null) {
                val ref = row[0]
                val mid = (l.top + l.bottom) / 2
                val refH = (ref.bottom - ref.top).coerceAtLeast(1)
                if (mid >= ref.top && mid <= ref.bottom && (l.bottom - l.top) < refH * 2) { row.add(l); continue }
            }
            rows.add(mutableListOf(l))
        }
        return rows.joinToString("\n") { r -> r.sortedBy { it.left }.joinToString("  ") { it.text.trim() } }
    }

    /** v3.2: 글자 인식 결과를 화면(웹)에 돌려주는 자바스크립트 */
    fun ocrJs(id: Int, text: String?, err: String?): String =
        "window.__joassamOcrDone&&window.__joassamOcrDone(" + id + "," + js(text ?: "") + "," + js(err ?: "") + ")"

    /** v3.2: 인식하기 좋은 크기 — 긴 변이 너무 크면 줄이고(메모리), 너무 작으면 키움(작은 글씨) */
    fun ocrScale(w: Int, h: Int): Float {
        val long = maxOf(w, h)
        if (long <= 0) return 1f
        if (long > 2400) return 2400f / long
        if (long < 1000) return 1000f / long
        return 1f
    }

    /** v3.3: 자동 업데이트를 지금 시작해도 되는지.
     *  - 사용자가 설치 확인 창을 닫은(취소한) 같은 버전은: 화면 밖(백그라운드)에서는 다시 시도하지 않고, 앱을 연 상태에서도 12시간이 지나야 다시 물어봄
     *  - 확인이 필요해서 알림을 이미 띄운 버전은 백그라운드에서 새로 시도하지 않음 (알림을 눌러 설치)
     */
    fun updateAllowed(now: Long, readyCode: Long, abortedCode: Long, abortedAt: Long, notifiedCode: Long, foreground: Boolean): Boolean {
        if (readyCode <= 0L) return false
        if (abortedCode == readyCode) return foreground && now - abortedAt >= 12L * 60 * 60 * 1000
        if (!foreground && notifiedCode == readyCode) return false
        return true
    }

    /** v3.5: 화면 맨 위에서 읽은 줄들을 주문관리 화면에 그대로 넘기는 글(JSON) — 어느 줄이 대화방 이름인지는 화면(웹)이 고름.
     *  각 줄: t=글자, a=앞에 프로필 글자, h=글씨 높이, cn/cp=휴대폰 연락처에서 찾은 이름·번호 */
    fun titlesJson(lines: List<TitleLine>, contacts: List<Pair<String, String>?>): String {
        val sb = StringBuilder("[")
        lines.take(15).forEachIndexed { i, l ->
            if (i > 0) sb.append(',')
            val c = contacts.getOrNull(i)
            sb.append("{\"t\":").append(js(l.text)).append(",\"a\":").append(if (l.avatar) "true" else "false")
                .append(",\"h\":").append(l.height)
                .append(",\"cn\":").append(js(c?.first ?: "")).append(",\"cp\":").append(js(c?.second ?: "")).append('}')
        }
        return sb.append(']').toString()
    }

    /** v3.4: 화면 위쪽에서 읽은 한 줄 (글자, 앞에 프로필 동그라미 글자가 붙었는지, 글씨 높이) */
    data class TitleLine(val text: String, val avatar: Boolean, val height: Int)

    /** 제목 줄에서 앞쪽 한글 이름만 남기기: "조숙희고객님 v2그라오행:" → "조숙희고객님" */
    fun cleanTitle(raw: String): String {
        val s = raw.trim().replace(Regex("^[<‹〈←\\s]+"), "")
        val m = Regex("[가-힣]{2,}(?:(?:\\s*[\\-_·]\\s*|\\s?)[가-힣]{1,6}){0,3}").find(s) ?: return s
        return m.value.trim()
    }

    /** v3.4: 말풍선 문장인지 ("오늘 다시 발송 하겠습니다", "잘해서 보내 주셍" 등) — 대화방 이름이 아님 */
    fun looksLikeSentence(t: String): Boolean {
        val raw = t.trim()
        val s = raw.replace(Regex("\\s+"), "")
        if (s.isEmpty()) return false
        if (raw.split(Regex("\\s+")).filter { it.isNotEmpty() }.size >= 4) return true
        if (Regex("(습니다|니다|세요|해요|어요|아요|에요|예요|네요|군요|래요|게요|까요|나요|지요|줘요|주셍|주세용|드려요|할게|할께|하께|합니당|해용)$").containsMatchIn(s)) return true
        if (s.length >= 4 && Regex("[요죠][.!?~]*$").containsMatchIn(s)) return true
        if (Regex("[.!?~]$").containsMatchIn(s)) return true
        return false
    }

    /** v3.4: 화면 맨 위 줄들 중에서 대화방 이름 고르기.
     *  예전: 글씨가 가장 큰 줄 → 반투명 제목줄 뒤로 비친 말풍선을 잘못 고름.
     *  지금: 문장처럼 생긴 줄, 복사한 문자 안에 그대로 있는 줄은 빼고, 프로필 글자 옆 줄을 먼저, 그다음 글씨 큰 줄. */
    fun pickTitle(lines: List<TitleLine>, clip: String): String {
        val clipN = clip.replace(Regex("\\s+"), "")
        var best = ""
        var bestScore = -1
        for (line in lines) {
            var s = cleanTitle(line.text)
            s = s.replace(Regex("^[<‹〈←\\s]+"), "").replace(Regex("[∨˅⌄vV>›〉\\s]+$"), "").trim()
            if (s.length < 2 || s.length > 20) continue
            if (!Regex("[가-힣]").containsMatchIn(s)) continue
            if (Regex("^\\d{1,2}:\\d{2}").containsMatchIn(s)) continue
            if (Regex("(오전|오후)\\s*\\d").containsMatchIn(s)) continue
            if (Regex("^(검색|메시지|채팅|대화|전화|통화|입력|보내기)$").matches(s)) continue
            if (looksLikeSentence(line.text) || looksLikeSentence(s)) continue
            val sn = s.replace(Regex("\\s+"), "")
            if (sn.length >= 3 && clipN.contains(sn)) continue
            val score = line.height + (if (line.avatar) 100000 else 0)
            if (score > bestScore) { bestScore = score; best = s }
        }
        return best
    }
}

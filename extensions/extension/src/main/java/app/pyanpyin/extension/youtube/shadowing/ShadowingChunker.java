package app.pyanpyin.extension.youtube.shadowing;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Deduplicates YouTube rolling ASR cues and merges fragments into natural sentence/thought chunks
 * suitable for proportional pause-and-repeat shadowing. Pure Java (API 26 safe, JVM testable).
 */
public final class ShadowingChunker {

    public static final class RawCue {
        public final long startMs;
        public final long endMs;
        public final String text;

        public RawCue(long startMs, long endMs, String text) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.text = text;
        }
    }

    public static final class SentenceChunk {
        public final long startMs;
        public final long endMs;
        public final String text;

        public SentenceChunk(long startMs, long endMs, String text) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.text = text;
        }

        public long durationMs() {
            return Math.max(0L, endMs - startMs);
        }
    }

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern BRACKET_TAG = Pattern.compile("^\\[[^\\]]+\\]$");
    private static final Pattern PAREN_TAG = Pattern.compile("^\\([^)]+\\)$");

    private static final long ASR_TOUCH_GAP_MS = 150L;
    private static final long SENTENCE_MIN_MS = 900L;
    private static final long SILENCE_GAP_MS = 500L;
    private static final long SILENCE_MIN_MS = 1000L;
    private static final long CLAUSE_SOFT_CAP_MS = 4500L;
    private static final long CHUNK_HARD_CAP_MS = 7000L;
    private static final long TRAILING_MATCH_GRACE_MS = 300L;

    private ShadowingChunker() {}

    public static String cleanText(String raw) {
        if (raw == null) return "";
        String s = raw.replace("\ufeff", "").replace("\u200b", " ");
        s = WHITESPACE.matcher(s).replaceAll(" ").trim();
        if (s.isEmpty()) return "";
        if (BRACKET_TAG.matcher(s).matches() || PAREN_TAG.matcher(s).matches()) {
            return "";
        }
        return s;
    }

    public static List<SentenceChunk> buildChunks(List<RawCue> rawCues) {
        List<SentenceChunk> result = new ArrayList<>();
        if (rawCues == null || rawCues.isEmpty()) {
            return result;
        }

        List<RawCue> cleaned = new ArrayList<>(rawCues.size());
        for (RawCue cue : rawCues) {
            if (cue == null || cue.endMs <= cue.startMs || cue.startMs < 0L) continue;
            String text = cleanText(cue.text);
            if (text.isEmpty()) continue;
            cleaned.add(new RawCue(cue.startMs, cue.endMs, text));
        }
        if (cleaned.isEmpty()) {
            return result;
        }

        cleaned.sort(Comparator.comparingLong((RawCue c) -> c.startMs)
                .thenComparingLong(c -> c.endMs));

        // Phase 1: Coalesce duplicate/growing rolling ASR lines.
        List<RawCue> deduped = new ArrayList<>(cleaned.size());
        for (RawCue next : cleaned) {
            if (deduped.isEmpty()) {
                deduped.add(next);
                continue;
            }
            RawCue prev = deduped.get(deduped.size() - 1);
            long gap = next.startMs - prev.endMs;
            if (gap <= ASR_TOUCH_GAP_MS) {
                if (next.text.equalsIgnoreCase(prev.text)) {
                    deduped.set(deduped.size() - 1,
                            new RawCue(prev.startMs, Math.max(prev.endMs, next.endMs), prev.text));
                    continue;
                }
                if (next.text.startsWith(prev.text)) {
                    deduped.set(deduped.size() - 1,
                            new RawCue(prev.startMs, Math.max(prev.endMs, next.endMs), next.text));
                    continue;
                }
                if (prev.text.endsWith(next.text)) {
                    deduped.set(deduped.size() - 1,
                            new RawCue(prev.startMs, Math.max(prev.endMs, next.endMs), prev.text));
                    continue;
                }
            }
            deduped.add(next);
        }

        // Phase 2: Merge short fragments into natural sentence/clause chunks.
        long chunkStart = deduped.get(0).startMs;
        long curEnd = deduped.get(0).endMs;
        StringBuilder sb = new StringBuilder(deduped.get(0).text);

        for (int i = 1; i < deduped.size(); i++) {
            RawCue next = deduped.get(i);
            long curDuration = curEnd - chunkStart;
            long silenceGap = next.startMs - curEnd;
            String curText = sb.toString();

            boolean shouldClose =
                    (endsWithSentencePunct(curText) && curDuration >= SENTENCE_MIN_MS)
                            || (silenceGap >= SILENCE_GAP_MS && curDuration >= SILENCE_MIN_MS)
                            || (curDuration >= CLAUSE_SOFT_CAP_MS && endsWithClausePunct(curText))
                            || (curDuration >= CHUNK_HARD_CAP_MS);

            if (shouldClose) {
                appendChunk(result, chunkStart, curEnd, curText);
                chunkStart = next.startMs;
                curEnd = next.endMs;
                sb.setLength(0);
                sb.append(next.text);
            } else {
                appendMergedText(sb, next.text);
                curEnd = Math.max(curEnd, next.endMs);
            }
        }
        appendChunk(result, chunkStart, curEnd, sb.toString());
        return result;
    }

    private static void appendChunk(List<SentenceChunk> out, long startMs, long endMs, String text) {
        String trimmed = text.trim();
        if (trimmed.isEmpty() || endMs <= startMs) return;
        if (!out.isEmpty()) {
            SentenceChunk prev = out.get(out.size() - 1);
            if (startMs <= prev.startMs) {
                // Guarantee strictly ascending startMs.
                if (endMs <= prev.endMs) {
                    return;
                }
                startMs = prev.startMs + 1L;
                if (endMs <= startMs) return;
            }
        }
        out.add(new SentenceChunk(startMs, endMs, trimmed));
    }

    private static void appendMergedText(StringBuilder sb, String nextText) {
        String cur = sb.toString();
        // Trim overlapping word/suffix prefix on rolling captions that shifted left.
        int maxOverlap = Math.min(cur.length(), nextText.length());
        for (int len = maxOverlap; len >= 6; len--) {
            if (cur.regionMatches(true, cur.length() - len, nextText, 0, len)) {
                String suffix = nextText.substring(len).trim();
                if (!suffix.isEmpty()) {
                    sb.append(' ').append(suffix);
                }
                return;
            }
        }
        sb.append(' ').append(nextText);
    }

    private static boolean endsWithSentencePunct(String text) {
        if (text.endsWith(".\"") || text.endsWith("?\"") || text.endsWith("!\"")
                || text.endsWith(".\u201d") || text.endsWith("?\u201d") || text.endsWith("!\u201d")) {
            return true;
        }
        char last = text.charAt(text.length() - 1);
        return last == '.' || last == '?' || last == '!' || last == '\u2026';
    }

    private static boolean endsWithClausePunct(String text) {
        char last = text.charAt(text.length() - 1);
        return last == ',' || last == ';' || last == ':' || last == '\u2014' || last == '\u2013';
    }

    public static int findChunkIndexAt(List<SentenceChunk> chunks, long timeMs) {
        if (chunks == null || chunks.isEmpty()) return -1;
        int low = 0;
        int high = chunks.size() - 1;
        int candidate = -1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            SentenceChunk c = chunks.get(mid);
            if (c.startMs <= timeMs) {
                candidate = mid;
                low = mid + 1;
            } else {
                high = mid - 1;
            }
        }
        if (candidate < 0) return -1;
        SentenceChunk c = chunks.get(candidate);
        if (timeMs <= c.endMs + TRAILING_MATCH_GRACE_MS) {
            return candidate;
        }
        return -1;
    }

    public static int findNearestPrecedingIndex(List<SentenceChunk> chunks, long timeMs) {
        if (chunks == null || chunks.isEmpty()) return -1;
        int low = 0;
        int high = chunks.size() - 1;
        int candidate = -1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (chunks.get(mid).startMs <= timeMs) {
                candidate = mid;
                low = mid + 1;
            } else {
                high = mid - 1;
            }
        }
        return candidate;
    }

    public static long computePauseMs(SentenceChunk chunk, ShadowingSettings.PauseMode mode) {
        if (chunk == null || mode == null || mode == ShadowingSettings.PauseMode.OFF) {
            return 0L;
        }
        if (mode == ShadowingSettings.PauseMode.WAIT_FOR_TAP) {
            return Long.MAX_VALUE;
        }
        long scaled = Math.round(chunk.durationMs() * mode.multiplier);
        return Math.max(mode.minMs, Math.min(mode.maxMs, scaled));
    }
}

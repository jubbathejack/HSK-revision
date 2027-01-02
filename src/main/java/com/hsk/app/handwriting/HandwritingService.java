package com.hsk.app.handwriting;

import com.hsk.app.handwriting.HandwritingModels.CharacterPracticeDto;
import com.hsk.app.handwriting.HandwritingModels.ComponentCharacterDto;
import com.hsk.app.handwriting.HandwritingModels.ComponentLevelGroup;
import com.hsk.app.handwriting.HandwritingModels.ComponentLookupResponse;
import com.hsk.app.handwriting.HandwritingModels.ConfusableItemDto;
import com.hsk.app.handwriting.HandwritingModels.ConfusableLookupResponse;
import com.hsk.app.handwriting.HandwritingModels.HandwritingConfigDto;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateRequest;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateResponse;
import com.hsk.app.handwriting.HandwritingModels.HandwritingTargetSummary;
import com.hsk.app.handwriting.HandwritingModels.RadicalSummary;
import com.hsk.app.handwriting.HandwritingModels.StrokeCheckRequest;
import com.hsk.app.handwriting.HandwritingModels.StrokeCheckResponse;
import com.hsk.app.handwriting.HandwritingModels.StrokeFeedback;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service coordinating character stroke retrieval, strict stroke-order evaluation,
 * and attempt persistence.
 */
@Service
public class HandwritingService {

    /**
     * Curated classic Chinese visually confusable character groups used to boost discrimination pairs.
     */
    private static final List<List<String>> CURATED_VISUAL_GROUPS = List.of(
            List.of("已", "己", "巳"),
            List.of("人", "入", "八"),
            List.of("大", "太", "犬"),
            List.of("天", "夫", "夭"),
            List.of("土", "士"),
            List.of("日", "曰", "目"),
            List.of("白", "百", "自"),
            List.of("未", "末"),
            List.of("木", "本", "禾"),
            List.of("刀", "力"),
            List.of("千", "干", "于"),
            List.of("午", "牛"),
            List.of("买", "卖"),
            List.of("乌", "鸟"),
            List.of("令", "今"),
            List.of("免", "兔"),
            List.of("拆", "折"),
            List.of("找", "我"),
            List.of("晴", "睛", "请", "清", "情"),
            List.of("辩", "辨", "瓣"),
            List.of("待", "持", "特"),
            List.of("喝", "渴"),
            List.of("拔", "拨"),
            List.of("休", "体"),
            List.of("住", "往"),
            List.of("低", "底"),
            List.of("候", "侯"),
            List.of("采", "彩"),
            List.of("崇", "祟"),
            List.of("赢", "嬴"));

    /**
     * Flattened immutable index mapping any curated character to its visual confusable peers.
     */
    private static final Map<String, Set<String>> CURATED_VISUAL_PEERS = buildCuratedVisualPeers();

    /**
     * Repository for Hanzi stroke geometry and attempt history.
     */
    private final HandwritingRepository repository;

    /**
     * Geometric matcher enforcing strict stroke order.
     */
    private final StrictStrokeMatcher strokeMatcher;

    /**
     * Configuration properties controlling handwriting canvas behavior.
     */
    private final HandwritingProperties properties;

    /**
     * Constructs the handwriting service with default handwriting properties.
     *
     * @param repository handwriting repository
     * @param strokeMatcher strict stroke matcher
     */
    public HandwritingService(HandwritingRepository repository, StrictStrokeMatcher strokeMatcher) {
        this(repository, strokeMatcher, new HandwritingProperties());
    }

    /**
     * Constructs the handwriting service.
     *
     * @param repository handwriting repository
     * @param strokeMatcher strict stroke matcher
     * @param properties handwriting configuration properties
     */
    @Autowired
    public HandwritingService(
            HandwritingRepository repository,
            StrictStrokeMatcher strokeMatcher,
            HandwritingProperties properties) {
        this.repository = repository;
        this.strokeMatcher = strokeMatcher;
        this.properties = properties;
    }

    /**
     * Returns client-readable handwriting canvas configuration derived from application settings.
     *
     * @return handwriting configuration DTO
     */
    public HandwritingConfigDto getConfig() {
        return new HandwritingConfigDto(
                properties.getNormalizedStrokeAnimationMode(),
                properties.isSmoothStrokeAnimation(),
                properties.isSnapStrokes(),
                properties.isThinStylusInk());
    }

    /**
     * Lists characters available for handwriting practice.
     *
     * @param level HSK level filter ({@code 0} for all HSK 1–9)
     * @param limit page size
     * @param offset pagination offset
     * @return list of character summaries
     */
    public List<HandwritingTargetSummary> listCharacters(int level, int limit, int offset) {
        return listCharacters(level, "", "", 0, 0, limit, offset);
    }

    /**
     * Lists characters available for handwriting practice with optional radical, component, and
     * stroke-count filters.
     *
     * @param level HSK level filter ({@code 0} for all HSK 1–9)
     * @param radical optional exact Kangxi radical filter
     * @param component optional radical or IDS component filter
     * @param minStrokes optional inclusive minimum stroke count
     * @param maxStrokes optional inclusive maximum stroke count
     * @param limit page size
     * @param offset pagination offset
     * @return list of character summaries
     */
    public List<HandwritingTargetSummary> listCharacters(
            int level,
            String radical,
            String component,
            int minStrokes,
            int maxStrokes,
            int limit,
            int offset) {
        return repository.listPracticeCharacters(
                level,
                radical == null ? "" : radical.trim(),
                component == null ? "" : component.trim(),
                Math.max(0, minStrokes),
                Math.max(0, maxStrokes),
                Math.clamp(limit, 1, 200),
                Math.max(0, offset));
    }

    /**
     * Lists distinct Kangxi radicals available in HSK 1–9 characters.
     *
     * @param level optional HSK level filter ({@code 0} for all levels)
     * @return list of radical summaries ordered by character count
     */
    public List<RadicalSummary> listRadicals(int level) {
        return repository.listRadicals(Math.clamp(level, 0, 9));
    }

    /**
     * Finds all characters sharing a radical or IDS component, grouped by HSK level.
     *
     * @param component single radical or component character
     * @param level optional HSK level filter ({@code 0} for all levels)
     * @return grouped component lookup response
     */
    public ComponentLookupResponse lookupComponent(String component, int level) {
        String clean = component == null ? "" : component.trim();
        if (clean.isEmpty()) {
            return new ComponentLookupResponse("", 0, List.of());
        }
        List<ComponentCharacterDto> matches = repository.findCharactersByComponent(clean, Math.clamp(level, 0, 9));
        Map<Integer, List<ComponentCharacterDto>> grouped = new LinkedHashMap<>();
        for (ComponentCharacterDto dto : matches) {
            grouped.computeIfAbsent(dto.firstHskLevel(), ignored -> new ArrayList<>()).add(dto);
        }
        List<ComponentLevelGroup> groups = grouped.entrySet().stream()
                .map(entry -> new ComponentLevelGroup(entry.getKey(), List.copyOf(entry.getValue())))
                .toList();
        return new ComponentLookupResponse(clean, matches.size(), groups);
    }

    /**
     * Finds ranked visually similar characters and same-pinyin homophones for a target character.
     *
     * @param character single UTF-8 CJK character
     * @return optional confusable lookup response, empty if character is unknown
     */
    public Optional<ConfusableLookupResponse> findConfusables(String character) {
        if (character == null || character.isBlank()) {
            return Optional.empty();
        }
        String ch = character.trim();
        Optional<CharacterPracticeDto> maybeTarget = repository.findCharacter(ch);
        if (maybeTarget.isEmpty()) {
            return Optional.empty();
        }
        CharacterPracticeDto target = maybeTarget.get();
        List<String> targetComponents = extractIdsComponents(target.decomposition(), target.radical());
        Set<String> curatedPeers = CURATED_VISUAL_PEERS.getOrDefault(ch, Set.of());

        Map<String, ScoredConfusable> visualCandidates = new LinkedHashMap<>();
        if (!curatedPeers.isEmpty()) {
            for (ComponentCharacterDto peer : repository.findCharactersByCharList(curatedPeers)) {
                if (!peer.character().equals(ch)) {
                    visualCandidates.put(peer.character(), new ScoredConfusable(
                            new ConfusableItemDto(
                                    peer.character(),
                                    peer.primaryEntryId(),
                                    peer.firstHskLevel(),
                                    peer.primaryPinyin(),
                                    peer.primaryDefinition(),
                                    peer.strokeCount(),
                                    peer.radical(),
                                    peer.decomposition(),
                                    "Classic visual pair"),
                            10));
                }
            }
        }

        List<ComponentCharacterDto> structuralPeers = repository.findCharactersByComponentsOrRadical(
                ch, target.radical(), targetComponents, 60);
        for (ComponentCharacterDto peer : structuralPeers) {
            if (peer.character().equals(ch)) {
                continue;
            }
            int score = 0;
            String reason = "";
            List<String> peerComponents = extractIdsComponents(peer.decomposition(), peer.radical());
            String sharedComp = findFirstSharedNonRadicalComponent(targetComponents, peerComponents, target.radical());
            if (sharedComp != null) {
                score += 6;
                reason = "Shared component " + sharedComp;
            }
            if (!target.radical().isBlank() && target.radical().equals(peer.radical())) {
                int diff = Math.abs(target.strokeCount() - peer.strokeCount());
                if (diff == 0) {
                    score += 4;
                    if (reason.isEmpty()) {
                        reason = "Same radical " + target.radical() + " & " + peer.strokeCount() + " strokes";
                    }
                } else if (diff <= 2) {
                    score += 2;
                    if (reason.isEmpty()) {
                        reason = "Same radical " + target.radical() + " (" + peer.strokeCount() + " str)";
                    }
                } else if (reason.isEmpty()) {
                    score += 1;
                    reason = "Same radical " + target.radical();
                }
            }
            if (score <= 0) {
                continue;
            }
            ScoredConfusable existing = visualCandidates.get(peer.character());
            if (existing == null) {
                visualCandidates.put(peer.character(), new ScoredConfusable(
                        new ConfusableItemDto(
                                peer.character(),
                                peer.primaryEntryId(),
                                peer.firstHskLevel(),
                                peer.primaryPinyin(),
                                peer.primaryDefinition(),
                                peer.strokeCount(),
                                peer.radical(),
                                peer.decomposition(),
                                reason),
                        score));
            } else if (existing.score() < score + 10) {
                // Keep curated label if present while boosting score when structure also overlaps.
                visualCandidates.put(peer.character(), new ScoredConfusable(existing.item(), existing.score() + score));
            }
        }

        List<ConfusableItemDto> visuallySimilar = visualCandidates.values().stream()
                .sorted(Comparator.<ScoredConfusable>comparingInt(ScoredConfusable::score).reversed()
                        .thenComparingInt(sc -> sc.item().hskLevel() == null ? 99 : sc.item().hskLevel())
                        .thenComparingInt(sc -> Math.abs(sc.item().strokeCount() - target.strokeCount())))
                .limit(8)
                .map(ScoredConfusable::item)
                .toList();

        List<ConfusableItemDto> homophones = repository.findCharacterHomophones(ch, target.pinyin(), 8);
        return Optional.of(new ConfusableLookupResponse(ch, visuallySimilar, homophones));
    }

    /**
     * Returns all curated classic visually confusable single characters supported by the explorer.
     *
     * @return immutable list of curated confusable characters
     */
    public List<String> getCuratedVisualConfusableCharacters() {
        return List.copyOf(CURATED_VISUAL_PEERS.keySet());
    }

    /**
     * Extracts ordered distinct structural component characters from an IDS decomposition string,
     * stripping Unicode Ideographic Description Characters ({@code U+2FF0..U+2FFF}) and placeholders.
     *
     * @param decomposition IDS structural string (e.g. {@code "⿰讠青"})
     * @param radical character's radical (included if distinct and non-blank)
     * @return ordered list of distinct component characters
     */
    public static List<String> extractIdsComponents(String decomposition, String radical) {
        Set<String> out = new LinkedHashSet<>();
        if (decomposition != null && !decomposition.isBlank()) {
            decomposition.codePoints().forEach(cp -> {
                if ((cp >= 0x2FF0 && cp <= 0x2FFF) || cp == '？' || cp == '?' || Character.isWhitespace(cp)) {
                    return;
                }
                out.add(new String(Character.toChars(cp)));
            });
        }
        if (radical != null && !radical.isBlank()) {
            String cleanRad = radical.trim();
            if (!"？".equals(cleanRad) && !"?".equals(cleanRad)) {
                out.add(cleanRad);
            }
        }
        return List.copyOf(out);
    }

    /**
     * Finds the first shared IDS component between two characters, preferring components other
     * than the primary radical so phonetic/stem components like {@code 青} take priority.
     *
     * @param firstComponents components of the target character
     * @param secondComponents components of the candidate peer
     * @param primaryRadical target character's primary radical
     * @return shared component character, or {@code null} if none beyond the primary radical
     */
    private String findFirstSharedNonRadicalComponent(
            List<String> firstComponents,
            List<String> secondComponents,
            String primaryRadical) {
        for (String comp : firstComponents) {
            if (!comp.equals(primaryRadical) && secondComponents.contains(comp)) {
                return comp;
            }
        }
        return null;
    }

    /**
     * Builds the symmetric lookup map from {@link #CURATED_VISUAL_GROUPS}.
     *
     * @return immutable map of character to curated visual peer set
     */
    private static Map<String, Set<String>> buildCuratedVisualPeers() {
        Map<String, Set<String>> map = new LinkedHashMap<>();
        for (List<String> group : CURATED_VISUAL_GROUPS) {
            for (String ch : group) {
                Set<String> peers = map.computeIfAbsent(ch, ignored -> new LinkedHashSet<>());
                for (String other : group) {
                    if (!other.equals(ch)) {
                        peers.add(other);
                    }
                }
            }
        }
        Map<String, Set<String>> immutable = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> entry : map.entrySet()) {
            immutable.put(entry.getKey(), Set.copyOf(entry.getValue()));
        }
        return Map.copyOf(immutable);
    }

    /**
     * Internal pair linking a visually similar candidate with its ranking score.
     *
     * @param item candidate confusable DTO
     * @param score composite similarity score
     */
    private record ScoredConfusable(ConfusableItemDto item, int score) {
    }

    /**
     * Loads full stroke practice geometry and active-profile weak stroke indices for a single character.
     *
     * @param character single UTF-8 CJK character
     * @return optional practice DTO
     */
    public Optional<CharacterPracticeDto> getCharacter(String character) {
        if (character == null || character.isBlank()) {
            return Optional.empty();
        }
        String ch = character.trim();
        return repository.findCharacter(ch).map(dto -> new CharacterPracticeDto(
                dto.character(),
                dto.firstHskLevel(),
                dto.strokeCount(),
                dto.radical(),
                dto.decomposition(),
                dto.pinyin(),
                dto.svgPaths(),
                dto.medians(),
                dto.audioClipKey(),
                dto.etymology(),
                dto.strokeComponents(),
                repository.findWeakStrokeIndices(ch)));
    }

    /**
     * Validates a single guided stroke at {@code request.strokeIndex()} without persisting.
     *
     * @param request guided stroke payload
     * @return optional stroke validation response, empty if character stroke data is unavailable
     */
    public Optional<StrokeCheckResponse> checkStroke(StrokeCheckRequest request) {
        String mode = "freehand".equals(request.mode()) ? "freehand" : "guided";
        return repository.findCharacter(request.character().trim())
                .map(dto -> strokeMatcher.checkSingleStroke(
                        request.strokeIndex(),
                        request.points(),
                        dto.medians(),
                        mode));
    }

    /**
     * Evaluates a complete character drawing strictly in stroke order and persists the attempt
     * alongside merged server- and client-detected failed stroke indices.
     *
     * @param request complete drawing evaluation payload
     * @return optional evaluation result, empty if character stroke data is unavailable
     */
    @Transactional
    public Optional<HandwritingEvaluateResponse> evaluate(HandwritingEvaluateRequest request) {
        String ch = request.character().trim();
        Optional<CharacterPracticeDto> maybeChar = repository.findCharacter(ch);
        if (maybeChar.isEmpty()) {
            return Optional.empty();
        }
        CharacterPracticeDto dto = maybeChar.get();
        HandwritingEvaluateResponse response = strokeMatcher.evaluateCharacter(
                ch, request.mode(), request.strokes(), dto.medians());
        TreeSet<Integer> failedIndices = new TreeSet<>();
        for (StrokeFeedback fb : response.strokeResults()) {
            if (!fb.matched() && fb.strokeIndex() >= 0 && fb.strokeIndex() < dto.strokeCount()) {
                failedIndices.add(fb.strokeIndex());
            }
        }
        if (request.missedStrokeIndices() != null) {
            for (Integer idx : request.missedStrokeIndices()) {
                if (idx != null && idx >= 0 && idx < dto.strokeCount()) {
                    failedIndices.add(idx);
                }
            }
        }
        repository.recordAttempt(
                ch,
                request.mode(),
                response.expectedStrokeCount(),
                response.actualStrokeCount(),
                response.orderMatched(),
                response.overallScore(),
                response.passed(),
                List.copyOf(failedIndices));
        return Optional.of(response);
    }
}

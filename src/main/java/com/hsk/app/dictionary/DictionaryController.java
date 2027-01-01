package com.hsk.app.dictionary;

import com.hsk.app.dictionary.DictionaryModels.DictionarySearchResponse;
import com.hsk.app.dictionary.DictionaryModels.HskEntryDetail;
import com.hsk.app.dictionary.DictionaryModels.PhraseSearchResponse;
import com.hsk.app.dictionary.DictionaryModels.WordLookupResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for offline dictionary search, HSK 3.0 entry details, tap-to-define word lookups,
 * and example phrase browsing.
 */
@RestController
@RequestMapping("/api")
@Validated
public class DictionaryController {

    /**
     * Service handling dictionary and phrase queries.
     */
    private final DictionaryService dictionaryService;

    /**
     * Constructs the dictionary REST controller.
     *
     * @param dictionaryService dictionary service bean
     */
    public DictionaryController(DictionaryService dictionaryService) {
        this.dictionaryService = dictionaryService;
    }

    /**
     * Searches or browses the HSK 3.0 dictionary and optional CC-CEDICT secondary entries.
     *
     * @param q optional search text (Chinese, pinyin, or English)
     * @param level HSK level filter ({@code 0} for all levels, or {@code 1..9})
     * @param type entry type filter ({@code all}, {@code character}, or {@code word})
     * @param includeCedict whether to include secondary CC-CEDICT matches
     * @param limit maximum HSK entries per page (1–100)
     * @param offset pagination offset
     * @return combined dictionary search response
     */
    @GetMapping("/dictionary/search")
    public DictionarySearchResponse search(
            @RequestParam(defaultValue = "") @Size(max = 100) String q,
            @RequestParam(defaultValue = "0") @Min(0) @Max(9) int level,
            @RequestParam(defaultValue = "all") @Size(max = 20) String type,
            @RequestParam(defaultValue = "true") boolean includeCedict,
            @RequestParam(defaultValue = "30") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) @Max(50000) int offset) {
        return dictionaryService.search(q, level, type, includeCedict, limit, offset);
    }

    /**
     * Retrieves detailed information for an HSK 3.0 vocabulary entry.
     *
     * @param id entry primary key
     * @return entry details or HTTP 404 if not found
     */
    @GetMapping("/dictionary/entries/{id}")
    public ResponseEntity<HskEntryDetail> getEntry(@PathVariable @Min(1) long id) {
        return dictionaryService.getEntryDetail(id)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Looks up a tapped word token across HSK 1–9, CC-CEDICT, and character stroke metadata.
     *
     * @param word Chinese word token
     * @return combined lookup response
     */
    @GetMapping("/dictionary/lookup")
    public WordLookupResponse lookupWord(@RequestParam @Size(min = 1, max = 32) String word) {
        return dictionaryService.lookupWord(word);
    }

    /**
     * Finds multi-character HSK compound words grouped by whether they start with, contain, or end
     * with the specified character.
     *
     * @param ch target single Chinese character
     * @param limit maximum compounds per bucket (1–50)
     * @return grouped compound word response
     */
    @GetMapping("/dictionary/compounds")
    public DictionaryModels.CompoundWordsResponse getCompounds(
            @RequestParam @Size(min = 1, max = 4) String ch,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int limit) {
        return dictionaryService.findCompounds(ch, limit);
    }

    /**
     * Searches or browses bundled example phrases.
     *
     * @param level HSK level filter ({@code 0} for all, or {@code 1..9})
     * @param q optional search text
     * @param limit page size (1–50)
     * @param offset pagination offset
     * @return paginated phrase list
     */
    @GetMapping("/phrases")
    public PhraseSearchResponse searchPhrases(
            @RequestParam(defaultValue = "0") @Min(0) @Max(9) int level,
            @RequestParam(defaultValue = "") @Size(max = 100) String q,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int limit,
            @RequestParam(defaultValue = "0") @Min(0) @Max(50000) int offset) {
        return dictionaryService.searchPhrases(level, q, limit, offset);
    }
}

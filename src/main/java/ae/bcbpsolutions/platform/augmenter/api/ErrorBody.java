package ae.bcbpsolutions.platform.augmenter.api;

import com.fasterxml.jackson.annotation.JsonInclude;

/** The error body of LLD 4.2. message is short English text, never content. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorBody(String code, String chain, String message) {
}

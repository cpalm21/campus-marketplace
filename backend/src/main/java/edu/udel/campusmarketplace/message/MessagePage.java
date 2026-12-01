package edu.udel.campusmarketplace.message;

import java.util.List;

/** Each page is chronological; nextCursor retrieves the next older page. */
public record MessagePage(List<MessageResponse> items, String nextCursor) {
}

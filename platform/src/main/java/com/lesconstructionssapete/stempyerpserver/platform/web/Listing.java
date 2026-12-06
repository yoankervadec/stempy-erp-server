package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.util.List;

/** What a hand-written list answers: {"data": [...], "page": {"limit", "offset"}}. */
public record Listing<T>(List<T> data, PageRequest page) {
}

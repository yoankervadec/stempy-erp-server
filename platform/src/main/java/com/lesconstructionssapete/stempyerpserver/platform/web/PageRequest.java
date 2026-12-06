package com.lesconstructionssapete.stempyerpserver.platform.web;

/**
 * The limit / offset of a hand-written list, from ?limit= (1 to MAX_LIMIT,
 * default DEFAULT_LIMIT) and ?offset= (RequestParams.page). The generic
 * QUERY routes page with QueryLimits instead.
 */
public record PageRequest(int limit, int offset) {

  public static final int DEFAULT_LIMIT = 50;
  public static final int MAX_LIMIT = 500;
}

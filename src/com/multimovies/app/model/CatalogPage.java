package com.multimovies.app.model;

import java.util.ArrayList;
import java.util.List;

/** Paginated catalog response for Explore / Genres / Collections / Networks. */
public class CatalogPage {
    public String title;
    public int currentPage = 1;
    public int totalPages = 1;
    public boolean hasNext = false;
    public final List<TitleItem> items = new ArrayList<TitleItem>();
}

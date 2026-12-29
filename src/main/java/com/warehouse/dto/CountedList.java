package com.warehouse.dto;

import java.util.List;

/**
 * Bir listenin istenen sayfası ve bütün satırlarının sayısı; sayaç kesilmiş listeyi değil gerçeği
 * gösterir.
 */
public record CountedList<T>(long total, List<T> items) {}

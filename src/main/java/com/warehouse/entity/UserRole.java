package com.warehouse.entity;

public enum UserRole {
    ADMIN,
    STOCK_IN,    // Can only add stock
    STOCK_OUT,   // Can only remove stock
    FINANCE      // Günlük only; no warehouse screens
}



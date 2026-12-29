package com.warehouse.constants;

/**
 * Business-layer reusable message templates.
 */
public final class BusinessMessages {

    private BusinessMessages() {}

    public static final String ID_PREFIX = "ID: ";
    public static final String SKU_PREFIX = "SKU: ";

    public static final String REQUIRED_MODE_VALUE_DIRECTION = "Mode, value and direction are required";
    public static final String INVALID_MODE = "Invalid mode";
    public static final String INVALID_DIRECTION = "Invalid direction";
    public static final String VALUE_MUST_BE_POSITIVE = "Value must be positive";
    public static final String PERCENTAGE_TOO_HIGH = "Percentage is unrealistically high";
    public static final String NO_PRODUCTS_FOR_BULK = "No products found matching bulk price update criteria";

    public static final String CATEGORY_CANNOT_BE_ITS_OWN_PARENT = "Category cannot be its own parent";
    public static final String CATEGORY_DESCENDANT_CANNOT_BE_PARENT = "Cannot set a descendant as parent";

    public static final String INVALID_CREDENTIALS = "Invalid credentials";

    public static final String USERNAME_ALREADY_EXISTS = "Username already exists";
    public static final String USER_NOT_FOUND = "User not found";

    public static final String CONFIRM_PAYMENT_FIRST = "Önce ödemeyi onaylayın";
    public static final String ORDER_STATUS_CHANGED =
            "Siparişin durumu değişti; makbuz artık bu siparişe bağlanamaz. Siparişi kontrol edip yeniden deneyin.";
    public static final String ORDER_HAS_NOTHING_LEFT =
            "Siparişin durumu değişti; seçilen ürünlerden bu siparişe ayrılmış mal kalmadı. "
                    + "Siparişi yeniden seçin ya da \"Siparişe bağlama\" seçeneğiyle devam edin.";
    public static final String CONSIGNED_ROW_NOT_CHOSEN =
            "%s için emanet depoda birden fazla müşterinin kaydı var; hangi kayıttan çıkacağını seçin.";
    public static final String SET_HAS_NO_STOCK =
            "%s bir ürün seti ve kendi stoğu yok; set yerine setin içindeki ürünleri ayrı ayrı ekleyin.";

    public static final String SLIP_NUMBER_EMPTY = "Fiş numarası en az bir harf ya da rakam içermelidir";
    public static final String SLIP_DATE_REQUIRED = "Elle fişin çıkış tarihini girin";
    public static final String SLIP_DATE_IN_FUTURE = "Elle fişin çıkış tarihi gelecekte olamaz";
    public static final String SLIP_CANNOT_BE_PLANNED =
            "Elle fişi olan çıkış ileri tarihli olamaz; mal zaten çıkmıştır";
    /** Fiş no, ilk makbuzun numarası, çıkış tarihi ve müşterisi. */
    public static final String SLIP_ALREADY_ENTERED = "\"%s\" numaralı fiş bu depo için zaten girilmiş: %s, %s, %s.";
    public static final String SLIP_STOCK_CORRECTED =
            "Fiş tarihinden sonra stoğu elle değiştirilmiş ürün var: %s. "
                    + "Her biri için \"Stoktan düş\" ya da \"Yalnızca makbuza yaz\" seçin.";
    public static final String SLIP_STOCK_NOT_CORRECTED =
            "%s yalnızca makbuza yazılamaz: fiş tarihinden sonra bu depodaki stoğu elle değiştirilmemiş.";
    public static final String RECORD_ONLY_NEEDS_NEW_UNITS =
            "\"Yalnızca makbuza yaz\" yalnızca elle fişe yeni yazılan adet için seçilebilir";
    public static final String SLIP_MATCHES_DELIVERED_ORDER =
            "Bu müşterinin bu ürünler için teslim edilmiş siparişi var; mal teslimde stoktan düşmüş olabilir. "
                    + "Siparişi seçin ya da bağlamadan devam edin.";
    /** Ürünler ve yazıldıkları makbuzlar. */
    public static final String SLIP_GOODS_ALREADY_ON_RECEIPT =
            "Bu müşterinin siparişi için makbuz zaten var: %s. "
                    + "Fiş aynı çıkışa aitse yeniden girmeyin, mal stoktan iki kez düşer. "
                    + "Ayrı bir çıkışsa \"Siparişe bağlama\" seçeneğiyle devam edin.";
}



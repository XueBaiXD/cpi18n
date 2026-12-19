package cn.comicalpixel.cpi18n.translate;

/**
 * 翻译器抽象：可以是离线词典，也可以是远程 AI。
 */
public interface Translator {

    /**
     * 同步翻译。
     *
     * @return 翻译结果，失败或无需翻译时返回 null
     */
    String translate(String text, String sourceLocale, String targetLocale) throws Exception;

    /**
     * 是否为可同步调用的翻译器（如离线词典），
     * 返回 true 时 TranslationService 会直接在主流程中取译文，不再异步等待。
     */
    default boolean isSynchronous() {
        return false;
    }
}

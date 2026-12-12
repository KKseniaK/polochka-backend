# Message contract

Error routes construct `ErrorResponse(ApiError.X)`. Responses include a machine `code` and compatibility `message`. Clients should localize by code/status, not compare or display arbitrary server text. API fallback copy lives in `src/main/resources/i18n/api_en.properties`; it is not an English version of the Android interface.

Service-owned content is centralized in `i18n/content_ru.properties` and `content_en.properties`, accessed by `ServiceText.text`. It includes email templates and existing human-readable API fields. `configureRequestLanguage` selects ru/en from Accept-Language (including variants and weights), falling back to Russian when absent, malformed or unsupported. Responses declare Content-Language and Vary: Accept-Language.

Language is scoped with a coroutine ThreadContextElement across dispatcher switches, not a mutable global locale. The mail queue captures the language explicitly and uses `ServiceText.textFor` when sending. Concurrent HTTP tests verify that RU/EN requests do not leak their language into each other; a local-mail integration test covers English recovery through HTTP and the background worker.

User-generated names, seeded catalog/recipe content and legacy unit/category parsing are separate data contracts. Previously generated family names remain stored names; they are not rewritten on language change. Resource bundles use UTF-8 on the configured Java runtime.

Do not log or place tokens/passwords in diagnostic copy. The recovery link is an argument only to the mail body. Tests verify error code/message availability, JSON fields, matching language-bundle keys and Unicode/formatting of mail templates. API error fallback messages remain English for compatibility; Android localizes them by code/status. No account language column or automatic content translation is introduced.

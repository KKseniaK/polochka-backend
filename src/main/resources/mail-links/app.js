"use strict";
(() => {
  const en = (navigator.language || "ru").toLowerCase().startsWith("en");
  const text = (ru, english) => en ? english : ru;
  document.documentElement.lang = en ? "en" : "ru";
  let token = location.hash.startsWith("#token=") ? location.hash.slice(7) : "";
  // The secret is retained only in this closure, never in browser storage or a query.
  history.replaceState(null, "", location.pathname);
  const title = document.getElementById("title"), message = document.getElementById("message");
  const form = document.getElementById("form"), button = document.getElementById("submit");
  const password = document.getElementById("password"), repeat = document.getElementById("repeat");
  const reset = location.pathname === "/auth/reset-password";
  const change = location.pathname === "/auth/change-email";
  const invite = location.pathname === "/family/invite";
  title.textContent = reset ? text("Новый пароль", "New password") : change ? text("Смена почты", "Change email") : invite ? text("Приглашение в семью", "Family invitation") : text("Подтверждение почты", "Verify email");
  if (!/^[A-Za-z0-9_-]{43}$/.test(token)) {
    token = ""; message.textContent = text("Откройте полную ссылку из письма. Если она устарела, запросите новую.", "Open the complete link from the email. Request a new one if it has expired."); return;
  }
  if (invite) {
    token = "";
    message.textContent = text("Откройте это письмо на телефоне с установленной «Полочкой» и перейдите по ссылке в приложении. Войдите с адресом, на который пришло приглашение, и подтвердите почту. Затем приложение покажет условия перехода в семью.", "Open this email on a phone with Polochka installed and follow the link in the app. Sign in with the email that received the invitation and verify it. The app will explain the family switch before you join."); return;
  }
  form.hidden = false;
  document.getElementById("passwords").hidden = !reset;
  document.getElementById("passwordLabel").textContent = text("Новый пароль", "New password");
  document.getElementById("repeatLabel").textContent = text("Повторите пароль", "Repeat password");
  button.textContent = reset ? text("Сменить пароль", "Change password") : text("Подтвердить", "Confirm");
  message.textContent = reset ? text("Не менее 15 символов, не более 72 байт UTF-8. После смены войдите заново на всех устройствах.", "At least 15 characters, at most 72 UTF-8 bytes. Sign in again on all devices afterwards.") : change ? text("Старый адрес останется действующим до подтверждения. После смены все сессии завершатся.", "Your old email stays active until confirmation. All sessions will end after the change.") : text("Подтвердите адрес нажатием кнопки. Это не выполняет вход в аккаунт.", "Press the button to verify your address. This does not sign you into an account.");
  form.addEventListener("submit", async event => {
    event.preventDefault();
    if (button.disabled || !token) return;
    if (reset && (Array.from(password.value).length < 15 || new TextEncoder().encode(password.value).length > 72 || password.value !== repeat.value)) {
      message.textContent = text("Проверьте длину пароля и совпадение двух полей.", "Check password length and make sure both fields match."); return;
    }
    button.disabled = true;
    try {
      const endpoint = reset ? "/auth/password/reset" : change ? "/auth/email/change/confirm" : "/auth/email/confirm";
      const response = await fetch(endpoint, {method: "POST", credentials: "omit", cache: "no-store", redirect: "error",
        headers: {"Content-Type": "application/json", "Accept-Language": en ? "en" : "ru"},
        body: JSON.stringify(reset ? {token, password: password.value} : {token})});
      if (response.status === (change ? 200 : 204)) {
        token = ""; form.hidden = true;
        message.textContent = reset || change ? text("Готово. Вернитесь в «Полочку» и войдите заново.", "Done. Return to Polochka and sign in again.") : text("Почта подтверждена. Вернитесь в приложение и обновите статус.", "Email verified. Return to the app and refresh the status.");
      } else if (response.status === 429) message.textContent = text("Слишком много попыток. Попробуйте позже.", "Too many attempts. Try again later.");
      else if (response.status >= 500) message.textContent = text("Сервер временно недоступен. Попробуйте позже.", "The server is temporarily unavailable. Try again later.");
      else message.textContent = text("Ссылка недействительна, устарела или адрес уже занят. Запросите новое письмо.", "This link is invalid or expired, or the address is taken. Request a new email.");
    } catch (_) { message.textContent = text("Не удалось подтвердить результат. Проверьте соединение и попробуйте ещё раз.", "Could not confirm the result. Check your connection and try again."); }
    finally { password.value = ""; repeat.value = ""; button.disabled = false; }
  });
})();

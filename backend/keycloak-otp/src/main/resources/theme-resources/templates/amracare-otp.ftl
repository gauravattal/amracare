<#-- AmraCare mobile OTP form. Field "otp"; button "resend". Texts in messages_{en,mr,hi}.properties. -->
<#import "template.ftl" as layout>
<@layout.registrationLayout displayMessage=true; section>
    <#if section = "header">
        ${msg("amracare.otp.title")}
    <#elseif section = "form">
        <p id="amracare-otp-sent">${msg("amracare.otp.sentTo", maskedPhone)}</p>
        <form id="kc-otp-form" class="${properties.kcFormClass!}" action="${url.loginAction}" method="post">
            <div class="${properties.kcFormGroupClass!}">
                <label for="otp" class="${properties.kcLabelClass!}">${msg("amracare.otp.label")}</label>
                <input id="otp" name="otp" type="text" inputmode="numeric" autocomplete="one-time-code" pattern="[0-9 ]*"
                       maxlength="7" class="${properties.kcInputClass!}" autofocus />
            </div>
            <div class="${properties.kcFormGroupClass!}">
                <input class="${properties.kcButtonClass!} ${properties.kcButtonPrimaryClass!} ${properties.kcButtonBlockClass!} ${properties.kcButtonLargeClass!}"
                       name="login" id="kc-login" type="submit" value="${msg("amracare.otp.submit")}" />
            </div>
        </form>
        <form id="kc-otp-resend" action="${url.loginAction}" method="post">
            <input type="hidden" name="resend" value="true" />
            <button type="submit" class="${properties.kcButtonClass!} ${properties.kcButtonDefaultClass!}">${msg("amracare.otp.resend")}</button>
        </form>
    </#if>
</@layout.registrationLayout>

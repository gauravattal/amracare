<#-- AmraCare phone number form (patient login). Field "phone". -->
<#import "template.ftl" as layout>
<@layout.registrationLayout displayMessage=true; section>
    <#if section = "header">
        ${msg("amracare.phone.title")}
    <#elseif section = "form">
        <form id="kc-phone-form" class="${properties.kcFormClass!}" action="${url.loginAction}" method="post">
            <div class="${properties.kcFormGroupClass!}">
                <label for="phone" class="${properties.kcLabelClass!}">${msg("amracare.phone.label")}</label>
                <input id="phone" name="phone" type="tel" inputmode="tel" autocomplete="tel" value="${(phone!'')}"
                       class="${properties.kcInputClass!}" autofocus />
            </div>
            <div class="${properties.kcFormGroupClass!}">
                <input class="${properties.kcButtonClass!} ${properties.kcButtonPrimaryClass!} ${properties.kcButtonBlockClass!} ${properties.kcButtonLargeClass!}"
                       name="next" id="kc-login" type="submit" value="${msg("amracare.phone.submit")}" />
            </div>
        </form>
    </#if>
</@layout.registrationLayout>

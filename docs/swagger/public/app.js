"use strict";
window.addEventListener("load", () => {
  const selector = document.getElementById("document");
  function showDocument() {
    // The URL comes exclusively from the three fixed local options, never query parameters.
    window.ui = SwaggerUIBundle({
      url: selector.value,
      dom_id: "#swagger-ui",
      deepLinking: false,
      validatorUrl: null,
      persistAuthorization: false,
      queryConfigEnabled: false,
      supportedSubmitMethods: ["get", "put", "post"],
      requestInterceptor: request => {
        // Pinned contracts target this deployment even when HTTPS uses a temporary port.
        const url = new URL(request.url, window.location.origin);
        if (url.origin !== window.location.origin) {
          throw new Error("Only this deployment's HTTPS origin is allowed.");
        }
        return request;
      }
    });
  }
  selector.addEventListener("change", showDocument);
  showDocument();
});

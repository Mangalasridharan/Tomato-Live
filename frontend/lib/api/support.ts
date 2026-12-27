import { apiRequestRoot } from "@/lib/api/client";
import type { SupportRequest, SupportResponse } from "@/types/ordering";

/**
 * POST /api/support/ask
 * Owning CUSTOMER only. Returns root-level SupportResponse.
 */
export async function askOrderSupport(
  request: SupportRequest
): Promise<SupportResponse> {
  return apiRequestRoot<SupportResponse>("/api/support/ask", {
    method: "POST",
    auth: true,
    body: {
      orderId: request.orderId,
      question: request.question.trim(),
    },
  });
}

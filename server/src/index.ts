const reply = (body: unknown, status = 200) => Response.json(body, { status, headers: { "Cache-Control": "no-store" } });

export default {
  async fetch(request): Promise<Response> {
    switch (`${request.method} ${new URL(request.url).pathname}`) {
      case "GET /health":
        return reply({ ok: true });
      default:
        return reply({ error: "not_found" }, 404);
    }
  },
} satisfies ExportedHandler<Env>;

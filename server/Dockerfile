# Build context: server/backend/
#   docker build -f server/Dockerfile server/backend
# Run (the binary needs a .env in its working directory and APP_KEY set):
#   docker run -p 8081:8081 -v whereabouts-data:/data \
#     -e ADMIN_TOKEN=<token> -e APP_KEY=<base64-32-byte-key> \
#     whereabouts-server
# --- build ---
FROM golang:1.27-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
RUN CGO_ENABLED=0 go build -ldflags="-s -w" -o /whereabouts-server .

# --- run ---
FROM alpine:3.21
RUN adduser -D -H whereabouts
WORKDIR /app
COPY --from=build /whereabouts-server /usr/local/bin/whereabouts-server
COPY --from=build /src/public ./public
COPY --from=build /src/storage ./storage
COPY --from=build /src/.env.example ./.env
RUN chown -R whereabouts ./storage
USER whereabouts
ENV DATABASE_URL=sqlite:/data/whereabouts.db
VOLUME /data
EXPOSE 8081
ENTRYPOINT ["/usr/local/bin/whereabouts-server", "serve", "--host=0.0.0.0", "--port=8081"]

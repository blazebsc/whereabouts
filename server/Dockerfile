# --- build ---
FROM golang:1.23-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
RUN CGO_ENABLED=0 go build -ldflags="-s -w" -o /whereabouts-server ./cmd/server

# --- run ---
FROM alpine:3.21
RUN adduser -D -H whereabouts
COPY --from=build /whereabouts-server /usr/local/bin/whereabouts-server
USER whereabouts
VOLUME /data
EXPOSE 8081
ENTRYPOINT ["/usr/local/bin/whereabouts-server", "-addr", ":8081", "-db", "/data/whereabouts.db"]

FROM node:22-slim AS build

WORKDIR /app
COPY package.json ./
RUN npm install
COPY tsconfig.json ./
COPY src ./src
RUN npm run build && npm prune --omit=dev

FROM node:22-slim
WORKDIR /app
COPY --from=build /app/node_modules ./node_modules
COPY --from=build /app/dist ./dist
COPY package.json ./
ENV DB_PATH=/data/data.db PORT=8080
VOLUME /data
EXPOSE 8080
CMD ["node", "dist/index.js"]
